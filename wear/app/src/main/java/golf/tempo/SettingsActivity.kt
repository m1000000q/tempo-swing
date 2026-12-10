package golf.tempo

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

/** Tempo range (green zone) and tournament mode. */
class SettingsActivity : Activity() {
    private val es = Locale("es", "ES")

    private var pathNote: TextView? = null

    override fun onResume() {
        super.onResume()
        val s = Settings(this)
        pathNote?.text = if (s.pathOffset.isNaN()) "Path sin calibrar: 5 putts rectos siguiendo una línea."
            else String.format(Locale("es", "ES"), "Path calibrado (± %.1f°). Recalibrá si movés el reloj en el grip.", s.pathSpread)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = Settings(this)
        val d = resources.displayMetrics.density
        val w = resources.displayMetrics.widthPixels
        val grey = Color.rgb(160, 175, 165)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding((w * 0.14).toInt(), (w * 0.14).toInt(), (w * 0.14).toInt(), (w * 0.22).toInt())
            minimumHeight = resources.displayMetrics.heightPixels
        }
        fun label(t: String, size: Float = 13f, c: Int = grey) = TextView(this).apply { text = t; textSize = size; setTextColor(c); gravity = Gravity.CENTER }
        fun stepper(name: String, get: () -> Double, set: (Double) -> Unit) {
            val v = TextView(this).apply {
                textSize = 20f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                text = String.format(es, "%.1f", get())
            }
            fun btn(t: String, delta: Double) = TextView(this).apply {
                text = t; textSize = 24f; setTextColor(Color.WHITE); setPadding((14 * d).toInt(), 0, (14 * d).toInt(), 0)
                setOnClickListener { set(((get() + delta) * 10).let { Math.round(it) / 10.0 }); v.text = String.format(es, "%.1f", get()) }
            }
            col.addView(label(name))
            col.addView(LinearLayout(this).apply { gravity = Gravity.CENTER; addView(btn("−", -0.1)); addView(v); addView(btn("+", 0.1)) })
        }
        col.addView(label("Rango de tempo", 16f, Color.WHITE))
        stepper("Mínimo", { s.minRatio }) { s.minRatio = it.coerceIn(1.5, s.maxRatio - 0.4) }
        stepper("Máximo", { s.maxRatio }) { s.maxRatio = it.coerceIn(s.minRatio + 0.4, 5.0) }
        col.addView(label("Amarillo a 0,2 de cada límite", 11f))

        val t = TextView(this).apply {
            textSize = 15f; gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            setPadding(0, (10 * d).toInt(), 0, (10 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (14 * d).toInt() }
        }
        fun paint() {
            t.text = if (s.tournament) "Modo torneo: SÍ" else "Modo torneo: NO"
            t.setTextColor(if (s.tournament) Color.BLACK else Color.WHITE)
            t.background = GradientDrawable().apply { setColor(if (s.tournament) Color.rgb(255, 210, 63) else Color.rgb(40, 40, 40)); cornerRadius = 22 * d }
        }
        paint()
        t.setOnClickListener { s.tournament = !s.tournament; paint() }
        col.addView(t)
        col.addView(label("En torneo solo hay distancias: el análisis del swing se apaga y no se leen los sensores de movimiento.", 11f))

        val hand = TextView(this).apply {
            textSize = 15f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            setPadding(0, (10 * d).toInt(), 0, (10 * d).toInt())
            background = GradientDrawable().apply { setColor(Color.rgb(40, 40, 40)); cornerRadius = 22 * d }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (14 * d).toInt() }
            text = if (s.leftHanded) "Putt: zurdo" else "Putt: diestro"
            setOnClickListener { s.leftHanded = !s.leftHanded; text = if (s.leftHanded) "Putt: zurdo" else "Putt: diestro" }
        }
        col.addView(hand)
        col.addView(label("Cambia el signo de la cara (abierta / cerrada).", 11f))

        val calib = TextView(this).apply {
            textSize = 15f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            setPadding(0, (10 * d).toInt(), 0, (10 * d).toInt())
            background = GradientDrawable().apply { setColor(Color.rgb(40, 40, 40)); cornerRadius = 22 * d }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (14 * d).toInt() }
            text = "Putt: calibrar path"
            setOnClickListener { startActivity(android.content.Intent(this@SettingsActivity, PuttActivity::class.java).putExtra(PuttActivity.CALIBRATE, true)) }
        }
        col.addView(calib)
        pathNote = label("", 11f).also { col.addView(it) }
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.BLACK); isVerticalScrollBarEnabled = false; addView(col) })
    }
}
