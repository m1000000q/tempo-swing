package golf.tempo

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.Locale

/**
 * Swing tempo. Tap to start/stop, long-press to clear the session.
 * Started with EXTRA_CALIBRATE it runs 5 practice swings and lists every detected value,
 * including the swings it discarded and why, with buttons to tune the two thresholds.
 */
class TempoActivity : Activity(), SensorEventListener {
    companion object { const val EXTRA_CALIBRATE = "calibrate"; const val CAL_SWINGS = 5 }

    private val green = Color.rgb(47, 191, 107)
    private val yellow = Color.rgb(255, 210, 63)
    private val red = Color.rgb(255, 90, 80)
    private val grey = Color.rgb(160, 175, 165)
    private val es = Locale("es", "ES")

    private lateinit var settings: Settings
    private lateinit var sm: SensorManager
    private var gyro: Sensor? = null
    private var accel: Sensor? = null
    private lateinit var vib: Vibrator
    private lateinit var status: TextView
    private lateinit var ratio: TextView
    private lateinit var verdictTv: TextView
    private lateinit var times: TextView
    private lateinit var session: TextView
    private lateinit var calList: TextView
    private var calibrate = false
    private var active = false
    private var lastShown = 0L
    private var samples = 0
    private var rateFrom = 0L
    private var hz = 0
    private var rejectedCount = 0
    private lateinit var swings: MutableList<Swing>
    private val calLines = ArrayList<String>()
    private var calDone = 0

    private lateinit var detector: SwingDetector

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this).also { it.migrate(this) }
        calibrate = intent.getBooleanExtra(EXTRA_CALIBRATE, false)
        swings = settings.swings()
        sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        @Suppress("DEPRECATION")
        vib = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        detector = SwingDetector(
            settings.detector,
            onPhase = { runOnUiThread { showPhase(it) } },
            onSwing = { sw -> runOnUiThread { onSwing(sw) } },
            onReject = { rj -> runOnUiThread { onReject(rj) } },
        )

        fun tv(size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
            textSize = size; setTextColor(color); gravity = Gravity.CENTER
            if (bold) typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        }
        status = tv(13f, grey)
        ratio = tv(46f, Color.WHITE, true).apply { text = "–" }
        verdictTv = tv(14f, Color.WHITE).apply { text = if (calibrate) "Calibración: 5 swings\nTocá para empezar" else "Tocá para empezar" }
        times = tv(15f, Color.WHITE, true)
        session = tv(12f, grey)
        calList = tv(12f, Color.WHITE).apply { gravity = Gravity.START }
        val w = resources.displayMetrics.widthPixels
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding((w * 0.12).toInt(), (w * 0.12).toInt(), (w * 0.12).toInt(), (w * 0.2).toInt())
            minimumHeight = resources.displayMetrics.heightPixels
            listOf(status, ratio, verdictTv, times, session).forEach { addView(it) }
            if (calibrate) { addView(calList); addThresholdControls(this) }
            setOnClickListener { toggle() }
            if (!calibrate) setOnLongClickListener { swings.clear(); settings.saveSwings(swings, this@TempoActivity); rejectedCount = 0; showSession(); buzz(longArrayOf(0, 80)); true }
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.BLACK); isVerticalScrollBarEnabled = false; addView(col) })
        showSession()
        when {
            settings.tournament -> { status.text = "Modo torneo: análisis apagado"; status.setTextColor(yellow); gyro = null }
            gyro == null -> { status.text = "Este reloj no tiene giroscopio"; status.setTextColor(yellow) }
            else -> status.text = "Detenido"
        }
    }

    /** Calibration: +/- buttons for the stillness and minimum-speed thresholds. */
    private fun addThresholdControls(parent: LinearLayout) {
        fun row(label: () -> String, minus: () -> Unit, plus: () -> Unit) {
            val lab = TextView(this).apply { textSize = 12f; setTextColor(grey); gravity = Gravity.CENTER; text = label() }
            fun btn(s: String, f: () -> Unit) = TextView(this).apply {
                text = s; textSize = 22f; setTextColor(Color.WHITE); setPadding(36, 0, 36, 0)
                setOnClickListener { f(); lab.text = label(); detector.config = settings.detector }
            }
            parent.addView(LinearLayout(this).apply { gravity = Gravity.CENTER; addView(btn("−", minus)); addView(lab); addView(btn("+", plus)) })
        }
        row({ "Quietud <${settings.stillDps.toInt()}°/s" }, { settings.stillDps = (settings.stillDps - 5).coerceAtLeast(5.0) }, { settings.stillDps = (settings.stillDps + 5).coerceAtMost(60.0) })
        row({ "Swing >${settings.minPeakDps.toInt()}°/s" }, { settings.minPeakDps = (settings.minPeakDps - 50).coerceAtLeast(150.0) }, { settings.minPeakDps = (settings.minPeakDps + 50).coerceAtMost(1500.0) })
    }

    private fun toggle() {
        val g = gyro ?: return
        active = !active
        if (active) {
            detector.config = settings.detector
            detector.reset(); samples = 0; rateFrom = 0L; hz = 0
            sm.registerListener(this, g, 5000) // 5 ms = 200 Hz, the max without extra permission
            accel?.let { sm.registerListener(this, it, 5000) }
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            sm.unregisterListener(this)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            status.text = "Detenido"; status.setTextColor(grey)
        }
    }

    override fun onSensorChanged(e: SensorEvent) {
        val t = e.timestamp / 1e6
        if (e.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            detector.feedAccel(t, e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble()); return
        }
        val k = 57.29578
        val x = e.values[0] * k; val y = e.values[1] * k; val z = e.values[2] * k
        detector.feed(t, x, y, z)
        // Diagnostics: while waiting for stillness show the live rotation and sample rate.
        samples++
        val now = SystemClock.elapsedRealtime()
        if (rateFrom == 0L) rateFrom = now
        if (now - rateFrom >= 1000) { hz = samples; samples = 0; rateFrom = now }
        if (detector.phase == Phase.ADDRESS && now - lastShown > 250) {
            lastShown = now
            val dps = kotlin.math.sqrt(x * x + y * y + z * z).toInt()
            status.text = "Quieto en el address…\ngiro $dps°/s (<${settings.stillDps.toInt()}) · $hz Hz"
        }
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    private fun showPhase(p: Phase) {
        if (!active) return
        when (p) {
            Phase.ADDRESS -> { status.text = "Quieto en el address…"; status.setTextColor(yellow) }
            Phase.READY -> { status.text = "Listo: pegale"; status.setTextColor(green); buzz(longArrayOf(0, 40)) }
            Phase.SWING -> { status.text = "Swing…"; status.setTextColor(yellow) }
            Phase.COOLDOWN -> { status.text = "Analizando…"; status.setTextColor(grey) }
        }
    }

    private fun onSwing(found: Swing) {
        val sw = found.copy(ts = System.currentTimeMillis())
        saveRaw(sw.ts, null)
        val b = band(sw.ratio, settings.minRatio, settings.maxRatio)
        ratio.text = String.format(es, "%.1f : 1", sw.ratio)
        ratio.setTextColor(when (b) { Band.GOOD -> green; Band.NEAR -> yellow; else -> red })
        val why = cause(sw, settings.swings(), settings.minRatio, settings.maxRatio)
        verdictTv.text = (why?.short() ?: verdict(sw, settings.minRatio, settings.maxRatio)) + if (!sw.topClear) " (top dudoso)" else ""
        times.text = "${sw.backMs} / ${sw.downMs} ms · ${sw.peakDps}°/s"
        when (b) {
            Band.GOOD -> buzz(longArrayOf(0, 40, 90, 40))                 // two soft
            Band.NEAR -> buzz(longArrayOf(0, 40, 90, 40))
            Band.FAST_DOWN -> buzz(longArrayOf(0, 70, 70, 70, 70, 70))    // three short
            Band.SLOW_DOWN -> buzz(longArrayOf(0, 600))                    // one long
        }
        if (calibrate) {
            calDone++
            calLines.add(String.format(es, "%d. %.1f:1  %d/%d ms  %d°/s\n   top %s · impacto %s", calDone, sw.ratio, sw.backMs, sw.downMs, sw.peakDps,
                if (sw.topClear) "claro" else "dudoso", if (sw.impactByAccel) "golpe" else "giro"))
            showCal()
        } else {
            swings.add(sw); settings.saveSwings(swings, this)
        }
        showSession()
    }

    private fun onReject(rj: Rejected) {
        saveRaw(System.currentTimeMillis(), rj.reason)
        rejectedCount++
        // The big numbers belong to the previous swing: grey them out so they are not misread.
        ratio.setTextColor(Color.rgb(90, 90, 90))
        verdictTv.text = "Descartado: ${rj.reason}"
        times.text = listOfNotNull(rj.backMs?.let { "$it" }, rj.downMs?.let { "$it ms" }).joinToString(" / ") + " · ${rj.peakDps}°/s"
        buzz(longArrayOf(0, 200))
        if (calibrate) {
            calDone++
            calLines.add("$calDone. Descartado: ${rj.reason}\n   ${rj.backMs ?: "–"}/${rj.downMs ?: "–"} ms  ${rj.peakDps}°/s")
            showCal()
        }
        showSession()
    }

    private fun showCal() {
        calList.text = calLines.joinToString("\n")
        if (calDone >= CAL_SWINGS && active) {
            toggle(); status.text = "Calibración terminada"; status.setTextColor(green)
            verdictTv.text = suggestion()
        }
    }

    /** A hint for the thresholds from the calibration swings. */
    private fun suggestion(): String {
        val disc = calLines.count { "Descartado" in it }
        return when {
            disc == 0 -> "Detectó los 5. Umbrales bien."
            calLines.any { "Subida muy corta" in it || "No encontré" in it } -> "Probá bajar «Quietud» o subir «Swing»."
            else -> "Descartó $disc. Revisá los valores abajo."
        }
    }

    private fun showSession() {
        if (calibrate) { session.text = "Swing ${minOf(calDone + 1, CAL_SWINGS)} de $CAL_SWINGS"; return }
        if (swings.isEmpty()) { session.text = "Mantené apretado para borrar"; return }
        val avg = swings.map { it.ratio }.average()
        val extra = if (rejectedCount > 0) " · $rejectedCount desc." else ""
        session.text = String.format(es, "%d swings · prom %.1f:1%s", swings.size, avg, extra)
    }

    /** Keeps the raw gyro of the last 30 movements on the watch, and sends each one to the phone. */
    private fun saveRaw(ts: Long, rejectedReason: String?) {
        try {
            val csv = "t_ms,gx,gy,gz\n" + detector.lastRaw.joinToString("\n") { r -> r.joinToString(",") { String.format(Locale.US, "%.2f", it) } }
            val dir = File(filesDir, "raw").apply { mkdirs() }
            File(dir, "$ts.csv").writeText(csv)
            dir.listFiles()?.sortedBy { it.name }?.dropLast(30)?.forEach { f ->
                f.delete(); f.nameWithoutExtension.toLongOrNull()?.let { PhoneSync.deleteRaw(this, it) }
            }
            PhoneSync.pushRaw(this, ts, csv, rejectedReason)
        } catch (_: Exception) {}
    }

    private fun buzz(p: LongArray) { try { vib.vibrate(VibrationEffect.createWaveform(p, -1)) } catch (_: Exception) {} }

    override fun onPause() {
        super.onPause()
        if (active) toggle()
    }
}
