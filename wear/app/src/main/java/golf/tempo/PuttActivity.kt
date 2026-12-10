package golf.tempo

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.View
import android.view.WindowManager
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Putting sensor: the watch strapped to the grip. Shows the face angle at impact (open / closed),
 * the path, the stroke tempo and the head speed. Tap to start/stop, long-press to clear.
 * Started with [CALIBRATE]: the next [CALIB_PUTTS] straight putts along a line set the path's target line.
 */
class PuttActivity : Activity(), SensorEventListener {
    companion object {
        const val CALIBRATE = "calibrate"
        const val CALIB_PUTTS = 5
        /** A calibration whose putts spread more than this (deg) is not taken. */
        const val CALIB_MAX_SPREAD = 4.0
    }
    private val calib = ArrayList<Double>()
    private lateinit var settings: Settings
    private lateinit var sm: SensorManager
    private var gyro: Sensor? = null
    private var accel: Sensor? = null
    private lateinit var vib: Vibrator
    private lateinit var screen: PuttScreen
    private lateinit var detector: PuttDetector
    private lateinit var putts: MutableList<Putt>
    private var active = false
    private var samples = 0
    private var rateFrom = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        putts = settings.putts()
        sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        @Suppress("DEPRECATION")
        vib = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        detector = PuttDetector(
            settings.leftHanded, settings.pathOffset,
            onState = { s -> runOnUiThread { screen.state = s; if (s == PuttDetector.State.ARMED && active) buzz(longArrayOf(0, 25)); screen.invalidate() } },
            onPutt = { p -> runOnUiThread { onPutt(p) } },
            onReject = { why, p -> runOnUiThread { onReject(why, p) } },
        )
        screen = PuttScreen(this).apply {
            putts = this@PuttActivity.putts
            calibrating = if (intent.getBooleanExtra(CALIBRATE, false)) 0 else -1
            calibrated = !settings.pathOffset.isNaN()
            message = when {
                settings.tournament -> "Modo torneo:\nanálisis apagado"
                gyro == null || accel == null -> "Este reloj no tiene\nlos sensores necesarios"
                else -> null
            }
            setOnClickListener { toggle() }
            setOnLongClickListener {
                this@PuttActivity.putts.clear(); settings.savePutts(this@PuttActivity.putts, this@PuttActivity); last = null; invalidate(); buzz(longArrayOf(0, 80)); true
            }
        }
        setContentView(screen)
    }

    private fun toggle() {
        if (settings.tournament) return
        val g = gyro ?: return; val a = accel ?: return
        active = !active
        if (active) {
            detector.leftHanded = settings.leftHanded
            detector.pathOffset = settings.pathOffset
            detector.reset(); samples = 0; rateFrom = 0L
            // as fast as the watch allows (the Galaxy Watch4 gave 100 Hz at 5 ms)
            sm.registerListener(this, a, SensorManager.SENSOR_DELAY_FASTEST)
            sm.registerListener(this, g, SensorManager.SENSOR_DELAY_FASTEST)
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            sm.unregisterListener(this)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        screen.active = active; screen.state = PuttDetector.State.WAIT_STILL; screen.invalidate()
    }

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            detector.feedAccel(e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble()); return
        }
        detector.feedGyro(e.timestamp / 1e9, e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble())
        samples++
        val now = e.timestamp / 1_000_000
        if (rateFrom == 0L) rateFrom = now
        if (now - rateFrom >= 2000) { screen.hz = (samples * 1000 / (now - rateFrom)).toInt(); samples = 0; rateFrom = now; screen.postInvalidate() }
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    private fun onPutt(found: Putt) {
        val p = found.copy(ts = System.currentTimeMillis())
        putts.add(p); settings.savePutts(putts, this)
        // keep recording 1 s after impact (the hit on the ball shows up there), then save the raw data
        screen.postDelayed({ saveRaw(p.ts, detector.rawCsv()) }, 1000)
        screen.last = p; screen.note = null
        if (screen.calibrating >= 0) { calibrate(p); screen.invalidate(); return }
        screen.invalidate()
        // one soft buzz when the face is within 1°, two when it is off
        buzz(if (abs(p.faceDeg) <= 1.0) longArrayOf(0, 50) else longArrayOf(0, 50, 90, 50))
    }

    /** One more straight putt for the path calibration; after [CALIB_PUTTS], keep it if they agree. */
    private fun calibrate(p: Putt) {
        if (p.pathRaw.isNaN()) return
        calib.add(p.pathRaw); screen.calibrating = calib.size
        if (calib.size < CALIB_PUTTS) { buzz(longArrayOf(0, 50)); return }
        val (offset, spread) = pathCalibration(calib)
        calib.clear()
        if (spread > CALIB_MAX_SPREAD) {
            screen.calibrating = 0
            screen.note = String.format(Locale("es", "ES"), "Muy dispares (± %.1f°): otra vez", spread)
            buzz(longArrayOf(0, 300)); return
        }
        settings.pathOffset = offset; settings.pathSpread = spread
        detector.pathOffset = offset
        screen.calibrating = -1; screen.calibrated = true
        screen.last = null
        screen.note = String.format(Locale("es", "ES"), "Path calibrado (± %.1f°)", spread)
        buzz(longArrayOf(0, 80, 80, 80, 80, 80))
    }

    /** Not taken as a putt: say so (one long buzz) and keep its data, to see why on the phone. */
    private fun onReject(why: String, p: Putt) {
        val ts = System.currentTimeMillis()
        screen.note = "Descartado: $why"; screen.invalidate()
        buzz(longArrayOf(0, 300))
        screen.postDelayed({ saveRaw(ts, detector.rawCsv(), why) }, 1000)
    }

    /** Keeps the raw data of the last 30 putts on the watch, and sends each one to the phone. */
    private fun saveRaw(ts: Long, csv: String, rejected: String? = null) {
        try {
            val dir = File(filesDir, "putt_raw").apply { mkdirs() }
            File(dir, "$ts.csv").writeText(csv)
            dir.listFiles()?.sortedBy { it.name }?.dropLast(30)?.forEach { f ->
                f.delete(); f.nameWithoutExtension.toLongOrNull()?.let { PhoneSync.deletePuttRaw(this, it) }
            }
            PhoneSync.pushPuttRaw(this, ts, csv, rejected)
        } catch (_: Exception) {}
    }

    private fun buzz(p: LongArray) { try { vib.vibrate(VibrationEffect.createWaveform(p, -1)) } catch (_: Exception) {} }

    override fun onPause() { super.onPause(); if (active) toggle() }
}

/** Round screen: status arc, face angle, face line against the target line, tempo and speed. */
class PuttScreen(ctx: Context) : View(ctx) {
    companion object {
        val GREEN = Color.rgb(48, 209, 88); val AMBER = Color.rgb(255, 210, 63); val RED = Color.rgb(255, 90, 80)
        val BLUE = Color.rgb(64, 156, 255); val GREY = Color.rgb(160, 175, 165); val DIM = Color.rgb(70, 70, 70)

        fun faceColor(deg: Double) = abs(deg).let { if (it <= 1.0) GREEN else if (it <= 2.5) AMBER else RED }
        fun faceLabel(deg: Double) = if (abs(deg) < 0.25) "Cuadrada" else if (deg > 0) "Cerrada" else "Abierta"
        fun pathColor(deg: Double) = abs(deg).let { if (it <= 2.0) GREEN else if (it <= 4.0) AMBER else RED }
        /** "1,5° FD" fuera-dentro (+), "DF" dentro-fuera (−), no letters when straight. */
        fun pathText(deg: Double) = String.format(Locale("es", "ES"), "%.1f°", abs(deg)) +
            if (abs(deg) < 0.5) "" else if (deg > 0) " FD" else " DF"
    }

    var state = PuttDetector.State.WAIT_STILL
    var active = false
    var hz = 0
    var last: Putt? = null
    var putts: List<Putt> = emptyList()
    /** Path calibration: putts done so far, or −1 when not calibrating. */
    var calibrating = -1
    var calibrated = false
    var message: String? = null
    /** Last discarded movement, shown until the next putt. */
    var note: String? = null
    private val es = Locale("es", "ES")
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bold = Typeface.create("sans-serif-condensed", Typeface.BOLD)

    init { setBackgroundColor(Color.BLACK) }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val cx = w / 2; val u = w / 100f

        // status arc at the top
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = 2.4f * u
        p.color = when {
            !active -> DIM
            state == PuttDetector.State.ARMED -> GREEN
            state == PuttDetector.State.WAIT_STILL -> AMBER
            else -> BLUE
        }
        c.drawArc(RectF(5 * u, 5 * u, w - 5 * u, height - 5 * u), 250f, 40f, false, p)
        p.style = Paint.Style.FILL

        message?.let { m -> m.lines().forEachIndexed { i, l -> text(c, l, cx, 46 * u + i * 9 * u, 7 * u, AMBER, true) }; return }

        val status = when {
            !active -> "Tocá para empezar"
            state == PuttDetector.State.ARMED -> "Listo"
            state == PuttDetector.State.WAIT_STILL -> "Quieto en el address…"
            else -> "Midiendo…"
        }
        text(c, status, cx, 16 * u, 5.5f * u, if (active && state == PuttDetector.State.ARMED) GREEN else GREY)

        val l = last
        if (calibrating >= 0) {
            text(c, "Calibrar path", cx, 30 * u, 7 * u, BLUE, true)
            text(c, "$calibrating / ${PuttActivity.CALIB_PUTTS}", cx, 48 * u, 15 * u, Color.WHITE, true)
            text(c, "Putts rectos siguiendo", cx, 60 * u, 5.5f * u, Color.WHITE)
            text(c, "la línea de la alfombra", cx, 67 * u, 5.5f * u, Color.WHITE)
            text(c, "cara cuadrada en el address", cx, 75 * u, 4.5f * u, GREY)
        } else if (l == null) {
            text(c, "Atá el reloj al grip", cx, 44 * u, 7 * u, Color.WHITE, true)
            text(c, "y hacé un putt", cx, 54 * u, 7 * u, Color.WHITE, true)
            text(c, "Mantené apretado: borrar", cx, 72 * u, 4.5f * u, GREY)
        } else {
            text(c, "Cara", cx, 25 * u, 5f * u, GREY)
            text(c, String.format(es, "%.1f°", abs(l.faceDeg)), cx, 42 * u, 17 * u, Color.WHITE, true)
            text(c, faceLabel(l.faceDeg), cx, 51 * u, 7 * u, faceColor(l.faceDeg), true)

            // seen from above, target straight up: square face line and the face (angle ×5 so it can be seen)
            val y0 = 59 * u
            p.strokeWidth = 0.8f * u; p.color = DIM
            c.drawLine(14 * u, y0, 86 * u, y0, p)
            val ang = Math.toRadians((l.faceDeg * 5).coerceIn(-12.0, 12.0))
            val len = 30 * u
            p.strokeWidth = 1.3f * u; p.color = faceColor(l.faceDeg)
            c.drawLine(cx - len * cos(ang).toFloat(), y0 + len * sin(ang).toFloat(), cx + len * cos(ang).toFloat(), y0 - len * sin(ang).toFloat(), p)
            // the path: where the head was moving (×5 too), + to the left
            if (!l.pathDeg.isNaN()) {
                val pa = Math.toRadians((l.pathDeg * 5).coerceIn(-40.0, 40.0))
                val r = 4.5f * u; val dx = (-r * sin(pa)).toFloat(); val dy = (-r * cos(pa)).toFloat()
                p.strokeWidth = 1f * u; p.color = pathColor(l.pathDeg)
                c.drawLine(cx - dx, y0 - dy, cx + dx, y0 + dy, p)
                val hx = cx + dx; val hy = y0 + dy; val back = Math.PI / 2 - pa
                for (s in listOf(-0.5, 0.5)) {
                    val a2 = back + s
                    c.drawLine(hx, hy, hx + (2.2f * u * cos(a2)).toFloat(), hy + (2.2f * u * sin(a2)).toFloat(), p)
                }
            }

            text(c, "Tempo", 24 * u, 67 * u, 4.3f * u, GREY)
            text(c, String.format(es, "%.1f:1", l.tempo), 24 * u, 75 * u, 7.5f * u, Color.WHITE, true)
            text(c, "Path", cx, 67 * u, 4.3f * u, GREY)
            if (l.pathDeg.isNaN()) text(c, if (calibrated) "—" else "calibrar", cx, 75 * u, 5f * u, DIM, true)
            else text(c, pathText(l.pathDeg), cx, 75 * u, 7.5f * u, pathColor(l.pathDeg), true)
            text(c, "Vel. m/s", 76 * u, 67 * u, 4.3f * u, GREY)
            text(c, String.format(es, "%.2f", l.speed), 76 * u, 75 * u, 7.5f * u, Color.WHITE, true)
        }
        // session line
        if (putts.isNotEmpty()) {
            val f = putts.map { it.faceDeg }
            val m = f.average()
            val sd = if (f.size > 1) sqrt(f.sumOf { (it - m) * (it - m) } / (f.size - 1)) else 0.0
            text(c, String.format(es, "%d putts · cara %+.1f° ± %.1f", putts.size, m, sd), cx, 84 * u, 4.3f * u, GREY)
        }
        val n = note
        if (n != null) text(c, n, cx, 91 * u, 4.3f * u, AMBER)
        else if (active && hz > 0) text(c, "$hz Hz", cx, 91 * u, 3.8f * u, DIM)
    }

    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, isBold: Boolean = false) {
        p.textSize = size; p.color = color; p.textAlign = Paint.Align.CENTER
        p.typeface = if (isBold) bold else Typeface.DEFAULT
        c.drawText(s, x, y, p)
    }
}
