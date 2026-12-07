package golf.tempo.phone

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import java.util.Locale

val GREEN = Color.rgb(47, 191, 107)
val YELLOW = Color.rgb(255, 210, 63)
val RED = Color.rgb(255, 90, 80)
val MUTED = Color.rgb(150, 165, 155)

fun bandColor(b: Band) = when (b) { Band.GOOD -> GREEN; Band.NEAR -> YELLOW; Band.OUT -> RED }

/** Ratio of every swing as a dot, over the player's range drawn as a green band. */
class RatioChart(ctx: Context) : View(ctx) {
    var swings: List<Swing> = emptyList(); set(v) { field = v; invalidate() }
    var min = 2.5; var max = 3.5
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = ctx.resources.displayMetrics.density

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val left = 34 * d; val right = 10 * d; val top = 10 * d; val bottom = 20 * d
        val lo = 1.5; val hi = 5.0
        fun y(r: Double) = (top + (hi - r.coerceIn(lo, hi)) / (hi - lo) * (h - top - bottom)).toFloat()
        p.style = Paint.Style.FILL
        p.color = Color.argb(45, 47, 191, 107); c.drawRect(left, y(max), w - right, y(min), p)
        p.color = Color.argb(35, 255, 210, 63)
        c.drawRect(left, y(max), w - right, y(max - 0.2), p); c.drawRect(left, y(min + 0.2), w - right, y(min), p)
        p.textSize = 11 * d; p.color = MUTED; p.textAlign = Paint.Align.RIGHT
        for (r in listOf(2.0, 3.0, 4.0, 5.0)) {
            c.drawText(String.format(Locale("es", "ES"), "%.0f:1", r), left - 6 * d, y(r) + 4 * d, p)
            p.strokeWidth = 1f; c.drawLine(left, y(r), w - right, y(r), p.apply { alpha = 60 }); p.alpha = 255
        }
        // What above and below the range mean, written on the chart itself.
        p.textAlign = Paint.Align.LEFT; p.textSize = 11 * d
        p.color = Color.rgb(255, 140, 130)
        c.drawText("▲ Más alto: bajada rápida (o subida larga)", left + 6 * d, y(hi) + 14 * d, p)
        c.drawText("▼ Más bajo: bajada lenta (o subida apurada)", left + 6 * d, y(lo) - 6 * d, p)
        p.color = Color.argb(200, 47, 191, 107); p.textAlign = Paint.Align.RIGHT
        c.drawText("tu rango", w - right - 4 * d, y(max) + 13 * d, p)
        if (swings.isEmpty()) return
        val n = swings.size
        val step = if (n == 1) 0f else (w - left - right - 12 * d) / (n - 1)
        // thin line joining the dots shows the trend
        p.color = Color.argb(90, 255, 255, 255); p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * d
        val path = Path()
        swings.forEachIndexed { i, s -> val x = left + 6 * d + i * step; if (i == 0) path.moveTo(x, y(s.ratio)) else path.lineTo(x, y(s.ratio)) }
        c.drawPath(path, p)
        p.style = Paint.Style.FILL
        swings.forEachIndexed { i, s ->
            p.color = bandColor(band(s.ratio, min, max))
            c.drawCircle(left + 6 * d + i * step, y(s.ratio), 4.5f * d, p)
        }
        p.color = MUTED; p.textAlign = Paint.Align.LEFT
        c.drawText("swing 1", left, h - 4 * d, p)
        p.textAlign = Paint.Align.RIGHT; c.drawText("swing $n", w - right, h - 4 * d, p)
    }
}

/** Rotation speed through one swing, with takeaway, top and impact as the watch measured them. */
class TraceView(ctx: Context) : View(ctx) {
    var raw: Raw? = null; set(v) { field = v; invalidate() }
    var swing: Swing? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = ctx.resources.displayMetrics.density

    override fun onDraw(c: Canvas) {
        val r = raw ?: return
        if (r.t.size < 2) return
        val w = width.toFloat(); val h = height.toFloat()
        val left = 8 * d; val right = 8 * d; val top = 18 * d; val bottom = 22 * d
        val t0 = r.t.first(); val t1 = r.t.last(); val mx = r.mag.max().coerceAtLeast(1.0)
        fun x(t: Double) = (left + (t - t0) / (t1 - t0) * (w - left - right)).toFloat()
        fun y(v: Double) = (h - bottom - v / mx * (h - top - bottom)).toFloat()
        val s = swing
        // Placed back from the impact (fastest moment): since 0.9 the recording can begin before the
        // takeaway (a forward press), so its first sample is not always the start of the swing.
        val tImp = s?.let { r.t[r.mag.indices.maxBy { r.mag[it] }] }
        val tTop = s?.let { tImp!! - it.downMs }; val tStart = s?.let { tTop!! - it.backMs } ?: t0
        // filled phases in neutral colours (green/yellow/red only ever mean good/near/out): up blue, down violet
        fun fill(a: Double, b: Double, col: Int) {
            val path = Path(); var started = false
            for (i in r.t.indices) {
                if (r.t[i] < a || r.t[i] > b) continue
                if (!started) { path.moveTo(x(r.t[i]), y(0.0)); started = true }
                path.lineTo(x(r.t[i]), y(r.mag[i]))
            }
            if (!started) return
            path.lineTo(x(b.coerceAtMost(t1)), y(0.0)); path.close()
            p.style = Paint.Style.FILL; p.color = col; c.drawPath(path, p)
        }
        if (tTop != null && tImp != null) { fill(tStart, tTop, Color.argb(160, 70, 150, 230)); fill(tTop, tImp, Color.argb(170, 170, 110, 230)) }
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.6f * d; p.color = Color.WHITE
        val line = Path()
        for (i in r.t.indices) if (i == 0) line.moveTo(x(r.t[i]), y(r.mag[i])) else line.lineTo(x(r.t[i]), y(r.mag[i]))
        c.drawPath(line, p)
        p.style = Paint.Style.FILL; p.textSize = 11 * d; p.color = MUTED; p.textAlign = Paint.Align.CENTER
        val marks = listOfNotNull(tStart to "Inicio", tTop?.let { it to "Top" }, tImp?.let { it to "Impacto" })
        for ((t, label) in marks) {
            c.drawRect(x(t) - 0.5f * d, top, x(t) + 0.5f * d, h - bottom, p)
            c.drawText(label, x(t).coerceIn(24 * d, w - 30 * d), h - 6 * d, p)
        }
        p.textAlign = Paint.Align.LEFT
        c.drawText("máx ${mx.toInt()}°/s", left, 12 * d, p)
    }
}
