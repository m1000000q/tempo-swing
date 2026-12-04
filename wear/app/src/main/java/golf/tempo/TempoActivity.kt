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
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.sqrt

class TempoActivity : Activity(), SensorEventListener {
    private val green = Color.rgb(47, 191, 107)
    private val flag = Color.rgb(255, 210, 63)
    private val grey = Color.rgb(160, 175, 165)

    private lateinit var sm: SensorManager
    private var gyro: Sensor? = null
    private lateinit var vib: Vibrator
    private lateinit var status: TextView
    private lateinit var ratio: TextView
    private lateinit var verdictTv: TextView
    private lateinit var times: TextView
    private lateinit var session: TextView
    private var active = false
    private var lastShown = 0L
    private var samples = 0
    private var rateFrom = 0L
    private var hz = 0
    private val swings = ArrayList<Swing>()

    private val detector = SwingDetector(
        onPhase = { runOnUiThread { showPhase(it) } },
        onSwing = { sw -> runOnUiThread { onSwing(sw) } },
        onReject = { msg -> runOnUiThread { verdictTv.text = msg; buzz(longArrayOf(0, 300)) } },
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        @Suppress("DEPRECATION")
        vib = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator

        fun tv(size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
            textSize = size; setTextColor(color); gravity = Gravity.CENTER
            if (bold) typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        }
        status = tv(13f, grey)
        ratio = tv(46f, Color.WHITE, true).apply { text = "–" }
        verdictTv = tv(14f, Color.WHITE).apply { text = "Tocá para empezar" }
        times = tv(15f, Color.WHITE, true)
        session = tv(12f, grey)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            val pad = (resources.displayMetrics.widthPixels * 0.12).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
            listOf(status, ratio, verdictTv, times, session).forEach { addView(it) }
            setOnClickListener { toggle() }
            setOnLongClickListener { swings.clear(); save(); showSession(); buzz(longArrayOf(0, 80)); true }
        }
        setContentView(root)
        load(); showSession()
        if (gyro == null) { status.text = "Este reloj no tiene giroscopio"; status.setTextColor(flag) }
        else status.text = "Detenido"
    }

    private fun toggle() {
        val g = gyro ?: return
        active = !active
        if (active) {
            detector.reset(); samples = 0; rateFrom = 0L; hz = 0
            sm.registerListener(this, g, 5000) // 5 ms = 200 Hz, the max without extra permission
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            sm.unregisterListener(this)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            status.text = "Detenido"; status.setTextColor(grey)
        }
    }

    override fun onSensorChanged(e: SensorEvent) {
        val (x, y, z) = Triple(e.values[0], e.values[1], e.values[2])
        val dps = sqrt((x * x + y * y + z * z).toDouble()) * 57.29578
        detector.feed(e.timestamp / 1e6, dps)
        // Diagnostics: while waiting for stillness show the live rotation and sample rate.
        samples++
        val now = android.os.SystemClock.elapsedRealtime()
        if (rateFrom == 0L) rateFrom = now
        if (now - rateFrom >= 1000) { hz = samples; samples = 0; rateFrom = now }
        if (detector.phase == Phase.ADDRESS && now - lastShown > 250) {
            lastShown = now
            status.text = "Quieto en el address…\ngiro ${dps.toInt()}°/s (<15) · $hz Hz"
        }
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    private fun showPhase(p: Phase) {
        if (!active) return
        when (p) {
            Phase.ADDRESS -> { status.text = "Quieto en el address…"; status.setTextColor(flag) }
            Phase.READY -> { status.text = "Listo: pegale"; status.setTextColor(green); buzz(longArrayOf(0, 40)) }
            Phase.SWING -> { status.text = "Swing…"; status.setTextColor(flag) }
            Phase.COOLDOWN -> { status.text = "Analizando…"; status.setTextColor(grey) }
        }
    }

    private fun onSwing(sw: Swing) {
        swings.add(sw); if (swings.size > 200) swings.removeAt(0); save()
        ratio.text = String.format(Locale("es", "AR"), "%.1f : 1", sw.ratio)
        ratio.setTextColor(if (sw.ratio in 2.7..3.3) green else flag)
        verdictTv.text = verdict(sw)
        times.text = "${sw.backMs} / ${sw.downMs} ms"
        showSession()
        buzz(longArrayOf(0, 60, 80, 60))
    }

    private fun showSession() {
        if (swings.isEmpty()) { session.text = "Mantené apretado para borrar"; return }
        val avg = swings.map { it.ratio }.average()
        session.text = String.format(Locale("es", "AR"), "%d swings · prom %.1f:1", swings.size, avg)
    }

    private fun buzz(p: LongArray) { try { vib.vibrate(VibrationEffect.createWaveform(p, -1)) } catch (_: Exception) {} }

    private fun save() {
        getPreferences(MODE_PRIVATE).edit()
            .putString("s", swings.joinToString(";") { "${it.backMs},${it.downMs},${it.peakDps}" }).apply()
    }

    private fun load() {
        val s = getPreferences(MODE_PRIVATE).getString("s", "") ?: ""
        s.split(";").filter { it.isNotBlank() }.forEach {
            val p = it.split(",").map(String::toInt); swings.add(Swing(p[0], p[1], p[2]))
        }
    }

    override fun onPause() {
        super.onPause()
        if (active) toggle()
    }
}
