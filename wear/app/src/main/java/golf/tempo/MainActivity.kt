package golf.tempo

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Start screen. In tournament mode only distances (and courses/settings) are offered. */
class MainActivity : Activity() {
    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val w = resources.displayMetrics.widthPixels
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            // Round screen: generous side margins, short top, room below so the last button can scroll up.
            setPadding((w * 0.15).toInt(), (w * 0.14).toInt(), (w * 0.15).toInt(), (w * 0.22).toInt())
            minimumHeight = resources.displayMetrics.heightPixels
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.BLACK); isVerticalScrollBarEnabled = false; addView(list) })
    }

    override fun onResume() { super.onResume(); build() }

    private fun build() {
        val d = resources.displayMetrics.density
        val tournament = Settings(this).tournament
        list.removeAllViews()
        fun button(label: String, bg: Int, fg: Int, go: () -> Unit) = TextView(this).apply {
            text = label; textSize = 16f; setTextColor(fg); gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            // Dark fills with light text: legible with Samsung's high-contrast text and colour settings.
            background = GradientDrawable().apply { setColor(bg); cornerRadius = 22 * d }
            setPadding(0, (8 * d).toInt(), 0, (8 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (6 * d).toInt() }
            setOnClickListener { go() }
        }
        val dark = Color.rgb(40, 40, 40)
        list.addView(TextView(this).apply {
            text = if (tournament) "Golf · modo torneo" else "Golf"; textSize = 14f; gravity = Gravity.CENTER
            setTextColor(if (tournament) Color.rgb(255, 210, 63) else Color.rgb(160, 175, 165))
        })
        list.addView(button("Distancias", Color.rgb(10, 107, 52), Color.WHITE) { open(GpsActivity::class.java) })
        if (!tournament) {
            list.addView(button("Tempo", dark, Color.rgb(255, 210, 63)) { open(TempoActivity::class.java) })
            list.addView(button("Putt", dark, Color.rgb(48, 209, 88)) { open(PuttActivity::class.java) })
            list.addView(button("Putt muñeca", dark, Color.rgb(48, 209, 88)) {
                startActivity(Intent(this, PuttActivity::class.java).putExtra(PuttActivity.WRIST, true))
            })
            list.addView(button("Historial", dark, Color.WHITE) { open(HistoryActivity::class.java) })
            list.addView(button("Calibrar", dark, Color.WHITE) {
                startActivity(Intent(this, TempoActivity::class.java).putExtra(TempoActivity.EXTRA_CALIBRATE, true))
            })
        }
        list.addView(button("Campos", dark, Color.WHITE) { open(CoursesActivity::class.java) })
        list.addView(button("Ajustes", dark, Color.WHITE) { open(SettingsActivity::class.java) })
    }

    private fun open(c: Class<*>) = startActivity(Intent(this, c))
}
