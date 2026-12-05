package golf.tempo

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

/** The session's swings, newest first, with the average. Long-press in Tempo clears it. */
class HistoryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = Settings(this).also { it.migrate(this) }
        val swings = s.swings()
        PhoneSync.pushSwings(this, encodeSwings(swings), s.minRatio, s.maxRatio) // make sure the phone has them
        val es = Locale("es", "ES")
        val w = resources.displayMetrics.widthPixels
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding((w * 0.14).toInt(), (w * 0.14).toInt(), (w * 0.14).toInt(), (w * 0.22).toInt())
        }
        fun tv(t: String, size: Float, c: Int, bold: Boolean = false) = TextView(this).apply {
            text = t; textSize = size; setTextColor(c); gravity = Gravity.CENTER
            if (bold) typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        }
        if (swings.isEmpty()) col.addView(tv("Sin swings todavía", 15f, Color.WHITE))
        else {
            col.addView(tv(String.format(es, "Promedio %.1f : 1", swings.map { it.ratio }.average()), 18f, Color.WHITE, true))
            col.addView(tv(String.format(es, "%d swings · %d°/s medio", swings.size, swings.map { it.peakDps }.average().toInt()), 12f, Color.rgb(160, 175, 165)))
            swings.withIndex().reversed().forEach { (i, sw) ->
                val c = when (band(sw.ratio, s.minRatio, s.maxRatio)) {
                    Band.GOOD -> Color.rgb(47, 191, 107); Band.NEAR -> Color.rgb(255, 210, 63); else -> Color.rgb(255, 90, 80)
                }
                col.addView(tv(String.format(es, "#%d  %.1f:1", i + 1, sw.ratio), 16f, c, true).apply { setPadding(0, 12, 0, 0) })
                col.addView(tv("${sw.backMs} / ${sw.downMs} ms · ${sw.peakDps}°/s" + if (!sw.topClear) " · top dudoso" else "", 12f, Color.WHITE))
            }
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.BLACK); isVerticalScrollBarEnabled = false; addView(col) })
    }
}
