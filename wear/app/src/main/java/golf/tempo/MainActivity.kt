package golf.tempo

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

/** Start screen: choose GPS (distances on the course) or Tempo (swing rhythm). */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        fun button(label: String, bg: Int, fg: Int, target: Class<*>) = TextView(this).apply {
            text = label; textSize = 20f; setTextColor(fg); gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            background = GradientDrawable().apply { setColor(bg); cornerRadius = 28 * d }
            setPadding(0, (14 * d).toInt(), 0, (14 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (10 * d).toInt() }
            setOnClickListener { startActivity(Intent(this@MainActivity, target)) }
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            val pad = (resources.displayMetrics.widthPixels * 0.16).toInt()
            setPadding(pad, pad, pad, pad)
            addView(TextView(this@MainActivity).apply {
                text = "Golf"; textSize = 16f; setTextColor(Color.rgb(160, 175, 165)); gravity = Gravity.CENTER
            })
            addView(button("Distancias", Color.rgb(10, 107, 52), Color.WHITE, GpsActivity::class.java))
            addView(button("Tempo", Color.rgb(255, 210, 63), Color.BLACK, TempoActivity::class.java))
        }
        setContentView(root)
    }
}
