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
import kotlin.concurrent.thread

/** Download courses at home over Wi-Fi so distances work on the course without internet. */
class CoursesActivity : Activity() {
    private val green = Color.rgb(47, 191, 107)
    private val grey = Color.rgb(160, 175, 165)
    private val rows = HashMap<String, TextView>()
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val pad = (resources.displayMetrics.widthPixels * 0.14).toInt()
            setPadding(pad, pad, pad, pad)
        }
        list.addView(TextView(this).apply { text = "Campos"; textSize = 18f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD) })
        list.addView(TextView(this).apply { text = "Vienen incluidos. Tocá uno para actualizarlo"; textSize = 12f; setTextColor(grey); gravity = Gravity.CENTER })
        for (k in KNOWN_COURSES) {
            val row = TextView(this).apply {
                textSize = 15f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                background = GradientDrawable().apply { setColor(Color.rgb(28, 40, 32)); cornerRadius = 22 * d; setStroke((1.5f * d).toInt(), Color.rgb(60, 80, 66)) }
                setPadding((10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (8 * d).toInt() }
                setOnClickListener { download(listOf(k)) }
            }
            rows[k.id] = row; list.addView(row)
        }
        list.addView(TextView(this).apply {
            text = "Actualizar todos"; textSize = 16f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            background = GradientDrawable().apply { setColor(Color.rgb(10, 107, 52)); cornerRadius = 22 * d }
            setPadding(0, (12 * d).toInt(), 0, (12 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (12 * d).toInt() }
            setOnClickListener { download(KNOWN_COURSES) }
        })
        list.addView(TextView(this).apply { text = "Datos © OpenStreetMap"; textSize = 11f; setTextColor(grey); gravity = Gravity.CENTER; setPadding(0, (10 * d).toInt(), 0, 0) })
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.BLACK); addView(list) })
        for (k in KNOWN_COURSES) show(k, null)
    }

    private fun show(k: KnownCourse, msg: String?) {
        val row = rows[k.id] ?: return
        val sum = CourseStore.summary(this, k.id)
        val line = when {
            sum == null -> "Sin datos"
            sum.first > 0 -> "✓ ${sum.first} hoyos"
            else -> "${sum.second} greens, hoyos sin numerar:\nmarcalos en Distancias"
        }
        row.text = k.name + "\n" + (msg ?: line)
        row.setTextColor(if (msg == null && sum != null && sum.first > 0) green else Color.WHITE)
    }

    private fun download(ks: List<KnownCourse>) {
        if (busy) return
        busy = true
        thread {
            for ((i, k) in ks.withIndex()) {
                if (i > 0) Thread.sleep(5000) // be gentle with the free server
                runOnUiThread { show(k, "Descargando…") }
                val r = CourseStore.download(this, k.id, k.centre, k.radius)
                runOnUiThread {
                    when {
                        r.holes == null -> show(k, "${r.error}. Tocá para reintentar")
                        r.holes == 0 -> show(k, "Sin hoyos en OpenStreetMap")
                        else -> show(k, null)
                    }
                }
            }
            busy = false
        }
    }
}
