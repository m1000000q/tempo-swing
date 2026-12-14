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
        /** The watch on the lead wrist instead of on the grip: tempo, backswing and speed, no face. */
        const val WRIST = "wrist"
        /** Putt tempo (backswing : downswing) taken as good on the wrist screen and buzz. */
        const val TEMPO_LO = 1.7
        const val TEMPO_HI = 2.3
        const val CALIB_PUTTS = 5
        /** A calibration whose putts spread more than this (deg) is not taken. */
        const val CALIB_MAX_SPREAD = 4.0
    }
    private val calib = ArrayList<Double>()
    private var downY = 0f
    private lateinit var settings: Settings
    private lateinit var sm: SensorManager
    private var gyro: Sensor? = null
    private var accel: Sensor? = null
    private lateinit var vib: Vibrator
    private lateinit var screen: PuttScreen
    private lateinit var detector: PuttDetector
    private lateinit var putts: MutableList<Putt>
    private var active = false
    private var wrist = false
    private var samples = 0
    private var rateFrom = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        putts = settings.putts()
        wrist = intent.getBooleanExtra(WRIST, false)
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
        ).also { it.wrist = wrist }
        screen = PuttScreen(this).apply {
            putts = this@PuttActivity.putts
            wrist = this@PuttActivity.wrist
            calibrating = if (!wrist && intent.getBooleanExtra(CALIBRATE, false)) 0 else -1
            calibrated = !settings.pathOffset.isNaN()
            message = when {
                settings.tournament -> "Modo torneo:\nanálisis apagado"
                gyro == null || accel == null -> "Este reloj no tiene\nlos sensores necesarios"
                else -> null
            }
            setOnTouchListener { _, e -> if (e.action == android.view.MotionEvent.ACTION_DOWN) downY = e.y; false }
            setOnClickListener {
                // stopped: the button at the bottom starts the path calibration
                if (!wrist && !active && message == null && downY > height * 0.84f) {
                    calib.clear(); calibrating = 0; note = null; invalidate()
                }
                toggle()
            }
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
        screen.trace = null
        screen.postDelayed({
            val tr = if (wrist) null else detector.trace()
            if (screen.last === p) screen.trace = tr
            saveRaw(p.ts, detector.rawCsv(), trace = tr)
        }, 1000)
        screen.last = p; screen.note = null
        if (screen.calibrating >= 0) { calibrate(p); screen.invalidate(); return }
        screen.invalidate()
        // one soft buzz when the face is within 1° (on the wrist: the tempo in range), two when it is off
        val good = if (wrist) p.tempo in TEMPO_LO..TEMPO_HI else abs(p.faceDeg) <= 1.0
        buzz(if (good) longArrayOf(0, 50) else longArrayOf(0, 50, 90, 50))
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
    private fun saveRaw(ts: Long, csv: String, rejected: String? = null, trace: Trace? = null) {
        try {
            val dir = File(filesDir, "putt_raw").apply { mkdirs() }
            File(dir, "$ts.csv").writeText(csv)
            dir.listFiles()?.sortedBy { it.name }?.dropLast(30)?.forEach { f ->
                f.delete(); f.nameWithoutExtension.toLongOrNull()?.let { PhoneSync.deletePuttRaw(this, it) }
            }
            PhoneSync.pushPuttRaw(this, ts, csv, rejected, trace?.encode())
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
        const val REPLAY_MS = 1500f
        const val SIDE_ZOOM = 2.0
        fun pathLabel(deg: Double) = if (abs(deg) < 0.5) "Recto" else if (deg > 0) "Fuera-dentro" else "Dentro-fuera"
        fun tempoColor(t: Double) = if (t in PuttActivity.TEMPO_LO..PuttActivity.TEMPO_HI) GREEN
            else if (t in PuttActivity.TEMPO_LO - 0.3..PuttActivity.TEMPO_HI + 0.4) AMBER else RED
        fun tempoLabel(t: Double) = if (t in PuttActivity.TEMPO_LO..PuttActivity.TEMPO_HI) "Buen ritmo"
            else if (t > PuttActivity.TEMPO_HI) "Subida larga" else "Subida corta"
        fun pathColor(deg: Double) = abs(deg).let { if (it <= 2.0) GREEN else if (it <= 4.0) AMBER else RED }
    }

    var state = PuttDetector.State.WAIT_STILL
    var active = false
    /** Watch on the wrist: tempo first, no face or path. */
    var wrist = false
    var hz = 0
    var last: Putt? = null
    var putts: List<Putt> = emptyList()
    /** Path calibration: putts done so far, or −1 when not calibrating. */
    var calibrating = -1
    var calibrated = false
    /** Trace of the last putt, played back from when it is set. */
    var trace: Trace? = null; set(v) { field = v; traceShownAt = System.currentTimeMillis(); invalidate() }
    private var traceShownAt = 0L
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
        } else if (wrist && l == null) {
            text(c, "Putt de muñeca", cx, 30 * u, 7 * u, BLUE, true)
            text(c, "Reloj en la muñeca", cx, 44 * u, 6.5f * u, Color.WHITE, true)
            text(c, "y hacé un putt", cx, 53 * u, 6.5f * u, Color.WHITE, true)
            text(c, "Mide tempo, subida y velocidad", cx, 64 * u, 4.5f * u, GREY)
            text(c, "Mantené apretado: borrar", cx, 72 * u, 4.5f * u, GREY)
        } else if (wrist && l != null) {
            val tc = tempoColor(l.tempo)
            text(c, "Tempo", cx, 25 * u, 4.5f * u, GREY)
            text(c, String.format(es, "%.1f:1", l.tempo), cx, 43 * u, 17 * u, tc, true)
            text(c, tempoLabel(l.tempo), cx, 51 * u, 5f * u, tc, true)
            text(c, "${l.backMs} ms subida · ${l.downMs} ms bajada", cx, 59 * u, 4.4f * u, GREY)
            text(c, "Subida", 33 * u, 69 * u, 4.3f * u, GREY)
            text(c, String.format(es, "%.0f°", l.backDeg), 33 * u, 78 * u, 7.5f * u, Color.WHITE, true)
            text(c, "Vel. m/s", 67 * u, 69 * u, 4.3f * u, GREY)
            text(c, String.format(es, "%.2f", l.speed), 67 * u, 78 * u, 7.5f * u, Color.WHITE, true)
        } else if (l == null) {
            text(c, "Atá el reloj al grip", cx, 44 * u, 7 * u, Color.WHITE, true)
            text(c, "y hacé un putt", cx, 54 * u, 7 * u, Color.WHITE, true)
            text(c, "Mantené apretado: borrar", cx, 72 * u, 4.5f * u, GREY)
        } else if (l.faceDeg.isNaN()) {
            // a wrist putt seen on the grip screen
            text(c, "Tempo", cx, 30 * u, 4.5f * u, GREY)
            text(c, String.format(es, "%.1f:1", l.tempo), cx, 46 * u, 14 * u, Color.WHITE, true)
            text(c, "putt de muñeca: sin cara", cx, 56 * u, 4.5f * u, GREY)
        } else {
            // face and path on top, like two gauges
            text(c, "Cara", 33 * u, 26 * u, 4.3f * u, GREY)
            text(c, String.format(es, "%.1f°", abs(l.faceDeg)), 33 * u, 37 * u, 11 * u, Color.WHITE, true)
            text(c, faceLabel(l.faceDeg), 33 * u, 44 * u, 5f * u, faceColor(l.faceDeg), true)
            text(c, "Path", 67 * u, 26 * u, 4.3f * u, GREY)
            if (l.pathDeg.isNaN()) {
                text(c, "—", 67 * u, 37 * u, 11 * u, DIM, true)
                text(c, if (calibrated) "" else "sin calibrar", 67 * u, 44 * u, 4.3f * u, DIM)
            } else {
                text(c, String.format(es, "%.1f°", abs(l.pathDeg)), 67 * u, 37 * u, 11 * u, Color.WHITE, true)
                text(c, pathLabel(l.pathDeg), 67 * u, 44 * u, 5f * u, pathColor(l.pathDeg), true)
            }

            val box = RectF(12 * u, 48 * u, 88 * u, 66 * u)
            val tr = trace
            if (tr != null) drawTrace(c, tr, l, box, u) else drawFaceLine(c, l, box.centerY(), u)

            text(c, "Tempo", 33 * u, 72 * u, 4.3f * u, GREY)
            text(c, String.format(es, "%.1f:1", l.tempo), 33 * u, 80 * u, 7.5f * u, Color.WHITE, true)
            text(c, "Vel. m/s", 67 * u, 72 * u, 4.3f * u, GREY)
            text(c, String.format(es, "%.2f", l.speed), 67 * u, 80 * u, 7.5f * u, Color.WHITE, true)
        }
        // session line
        val faced = putts.filter { !it.faceDeg.isNaN() }
        if (wrist && putts.isNotEmpty() && !(!active && note != null)) {
            val tp = putts.filter { it.faceDeg.isNaN() }.map { it.tempo }.ifEmpty { putts.map { it.tempo } }
            val m = tp.average()
            val sd = if (tp.size > 1) sqrt(tp.sumOf { (it - m) * (it - m) } / (tp.size - 1)) else 0.0
            text(c, String.format(es, "%d %s · tempo %.1f ± %.1f", tp.size, if (tp.size == 1) "putt" else "putts", m, sd), cx, 87 * u, 4.1f * u, GREY)
        } else if (!wrist && faced.isNotEmpty() && !(!active && calibrating < 0 && note != null)) {
            val f = faced.map { it.faceDeg }
            val m = f.average()
            val sd = if (f.size > 1) sqrt(f.sumOf { (it - m) * (it - m) } / (f.size - 1)) else 0.0
            text(c, String.format(es, "%d %s · cara %+.1f° ± %.1f", faced.size, if (faced.size == 1) "putt" else "putts", m, sd), cx, 87 * u, 4.1f * u, GREY)
        }
        val n = note
        if (!active && calibrating < 0 && wrist) {
            if (n != null) text(c, n, cx, 93 * u, 4.1f * u, AMBER)
        } else if (!active && calibrating < 0) {
            // button: start the path calibration
            p.style = Paint.Style.FILL; p.color = Color.rgb(20, 45, 80)
            c.drawRoundRect(RectF(cx - 15 * u, 89 * u, cx + 15 * u, 96.5f * u), 4 * u, 4 * u, p)
            text(c, if (calibrated) "Recalibrar path" else "Calibrar path", cx, 94 * u, 3.9f * u, BLUE, true)
        } else if (n != null) text(c, n, cx, 93 * u, 4.1f * u, AMBER)
        else if (active && hz > 0) text(c, "$hz Hz", cx, 93 * u, 3.6f * u, DIM)
        if (!wrist && !active && calibrating < 0 && n != null) text(c, n, cx, 87 * u, 4.1f * u, AMBER)
    }

    /** The square line and the face at impact (angle ×5), when there is no trace yet. */
    private fun drawFaceLine(c: Canvas, l: Putt, y0: Float, u: Float) {
        val cx = width / 2f
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = 0.8f * u; p.color = DIM
        c.drawLine(14 * u, y0, 86 * u, y0, p)
        val ang = Math.toRadians((l.faceDeg * 5).coerceIn(-12.0, 12.0)); val len = 30 * u
        p.strokeWidth = 1.3f * u; p.color = faceColor(l.faceDeg)
        c.drawLine(cx - len * cos(ang).toFloat(), y0 + len * sin(ang).toFloat(), cx + len * cos(ang).toFloat(), y0 - len * sin(ang).toFloat(), p)
        p.style = Paint.Style.FILL
    }

    /**
     * The head seen from above as the golfer sees it: target to the left for a right-hander (right
     * for a left-hander), the golfer's feet at the bottom. Backswing grey, through the ball in the path
     * colour, played back once over [REPLAY_MS]. The sideways motion is drawn ×[SIDE_ZOOM].
     */
    private fun drawTrace(c: Canvas, tr: Trace, l: Putt, box: RectF, u: Float) {
        val dir = if (tr.leftHanded) 1.0 else -1.0 // screen x of "towards the target"
        val lo = minOf(tr.along.minOf { it * dir }, -0.05); val hi = maxOf(tr.along.maxOf { it * dir }, 0.05)
        val k = box.width() / (hi - lo).toFloat()
        val x0 = box.left - lo.toFloat() * k; val y0 = box.centerY()
        fun px(i: Int) = x0 + (tr.along[i] * dir).toFloat() * k
        // + side (out-to-in) moves towards the golfer, who stands below
        fun py(i: Int) = (y0 + tr.side[i] * SIDE_ZOOM * k).toFloat().coerceIn(box.top, box.bottom)
        // grid (squares) and the target line
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = 0.4f * u; p.color = Color.rgb(40, 40, 40)
        val cell = box.height() / 4
        for (j in 0..4) c.drawLine(box.left, box.top + j * cell, box.right, box.top + j * cell, p)
        var gx = x0; while (gx > box.left) gx -= cell
        while (gx <= box.right) { if (gx >= box.left) c.drawLine(gx, box.top, gx, box.bottom, p); gx += cell }
        p.strokeWidth = 0.8f * u; p.color = DIM; c.drawLine(box.left, y0, box.right, y0, p)
        // the stroke, up to the replay time
        val n = tr.along.size
        val shown = (((System.currentTimeMillis() - traceShownAt).toFloat() / REPLAY_MS).coerceIn(0f, 1f) * (n - 1)).toInt()
        val through = pathColor(if (l.pathDeg.isNaN()) 0.0 else l.pathDeg)
        p.strokeWidth = 1.2f * u
        for (i in 1..shown) {
            p.color = when { i <= tr.top -> GREY; i <= tr.impact -> through; else -> Color.argb(140, Color.red(through), Color.green(through), Color.blue(through)) }
            c.drawLine(px(i - 1), py(i - 1), px(i), py(i), p)
        }
        // the putter: at address, then the face at impact (angle ×5)
        val hit = shown >= tr.impact
        val fx = if (hit) px(tr.impact) else x0; val fy = if (hit) py(tr.impact) else y0
        val fa = if (hit) Math.toRadians((l.faceDeg * 5).coerceIn(-30.0, 30.0)) else 0.0
        val h = 4.5f * u
        p.color = Color.WHITE; p.strokeWidth = 1.6f * u
        c.drawLine(fx + (h * sin(fa)).toFloat(), fy + (h * cos(fa)).toFloat(), fx - (h * sin(fa)).toFloat(), fy - (h * cos(fa)).toFloat(), p)
        p.style = Paint.Style.FILL
        if (shown < n - 1) postInvalidateOnAnimation()
    }

    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, isBold: Boolean = false) {
        p.textSize = size; p.color = color; p.textAlign = Paint.Align.CENTER
        p.typeface = if (isBold) bold else Typeface.DEFAULT
        c.drawText(s, x, y, p)
    }
}
