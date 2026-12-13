package golf.tempo.phone

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/** Light theme: white cards on a pale green-grey page, deep green as the main accent. */
object P {
    val BG = Color.rgb(238, 242, 237)
    val CARD = Color.WHITE
    val INK = Color.rgb(18, 33, 24)
    val MUTED = Color.rgb(40, 62, 72)
    val LINE = Color.rgb(226, 231, 224)
    val DEEP = Color.rgb(13, 87, 50)
    val GREEN = Color.rgb(36, 160, 94)
    val MINT = Color.rgb(205, 238, 214)
    val AMBER = Color.rgb(196, 112, 0)
    val RED = Color.rgb(206, 52, 44)
    val BLUE = Color.rgb(59, 130, 246)
    val VIOLET = Color.rgb(139, 92, 246)
}

val MUTED = P.MUTED
val es = Locale("es", "ES")

fun bandColor(b: Band) = when (b) { Band.GOOD -> P.GREEN; Band.NEAR -> P.AMBER; Band.OUT -> P.RED }

private val BOLD = Typeface.create("sans-serif-condensed", Typeface.BOLD)
private val MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL)

/**
 * Half-circle dial: grey track over [lo, hi], the reference zone in mint, and a marker at the value.
 * With [progress] it is a filled gauge from lo to the value instead (e.g. "% in range").
 */
class Dial(ctx: Context) : View(ctx) {
    var lo = 0.0; var hi = 1.0
    var refLo: Double? = null; var refHi: Double? = null
    var value = 0.0
    var valueText = ""
    var color = P.GREEN
    var progress = false
    var onDark = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = ctx.resources.displayMetrics.density

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (width * 0.62f).toInt())
    }

    override fun onDraw(c: Canvas) {
        val sw = (if (progress) 11f else 8f) * d
        val r = minOf(width / 2f - sw, height - sw * 1.2f - 2 * d)
        val cx = width / 2f; val cy = r + sw / 2 + 2 * d
        val box = RectF(cx - r, cy - r, cx + r, cy + r)
        fun ang(v: Double) = 180f + 180f * ((v.coerceIn(lo, hi) - lo) / (hi - lo)).toFloat()
        p.style = Paint.Style.STROKE; p.strokeWidth = sw; p.strokeCap = Paint.Cap.ROUND
        p.color = if (onDark) Color.argb(60, 255, 255, 255) else P.LINE
        c.drawArc(box, 180f, 180f, false, p)
        if (progress) {
            p.color = color; c.drawArc(box, 180f, ang(value) - 180f, false, p)
        } else {
            val a = refLo; val b = refHi
            if (a != null && b != null) { p.color = P.MINT; p.strokeCap = Paint.Cap.BUTT; c.drawArc(box, ang(a), ang(b) - ang(a), false, p) }
            // ticks at the ends of the reference zone
            p.strokeCap = Paint.Cap.ROUND
            val t = Math.toRadians(ang(value).toDouble())
            val mx = cx + r * cos(t).toFloat(); val my = cy + r * sin(t).toFloat()
            p.style = Paint.Style.FILL; p.color = Color.WHITE; c.drawCircle(mx, my, sw * 0.95f, p)
            p.color = color; c.drawCircle(mx, my, sw * 0.65f, p)
        }
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.typeface = BOLD
        p.color = if (onDark) Color.WHITE else P.INK
        p.textSize = r * 0.5f
        c.drawText(valueText, cx, cy - r * 0.05f, p)
    }
}

/** Ratio of each swing as a rounded bar over the player's range; tap one to open it. */
class PillChart(ctx: Context) : View(ctx) {
    var swings: List<Swing> = emptyList(); set(v) { field = v; invalidate() }
    var min = 2.5; var max = 3.5
    var selected = -1; set(v) { field = v; invalidate() }
    var onSelect: (Int) -> Unit = {}
    private val shown = 30
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = ctx.resources.displayMetrics.density
    private val lo = 1.5; private val hi = 4.4
    private val left get() = 30 * d
    private val right get() = 6 * d
    private val first get() = (swings.size - shown).coerceAtLeast(0)
    private fun slot() = (width - left - right) / maxOf(1, swings.size - first)

    override fun onDraw(c: Canvas) {
        val top = 30 * d; val bottom = 22 * d
        val h = height - top - bottom
        fun y(r: Double) = top + ((hi - r.coerceIn(lo, hi)) / (hi - lo) * h).toFloat()
        // range band with dashed limits
        p.style = Paint.Style.FILL; p.color = Color.argb(110, 205, 238, 214)
        c.drawRoundRect(RectF(left, y(max), width - right, y(min)), 8 * d, 8 * d, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.2f * d; p.color = Color.argb(140, 36, 160, 94)
        p.pathEffect = DashPathEffect(floatArrayOf(5 * d, 4 * d), 0f)
        c.drawLine(left, y(max), width - right, y(max), p); c.drawLine(left, y(min), width - right, y(min), p)
        p.pathEffect = null
        p.style = Paint.Style.FILL; p.textSize = 10.5f * d; p.typeface = MEDIUM; p.textAlign = Paint.Align.RIGHT
        for (r in listOf(2.0, 3.0, 4.0)) { p.color = P.MUTED; c.drawText(String.format(es, "%.0f:1", r), left - 6 * d, y(r) + 4 * d, p) }
        if (swings.isEmpty()) return
        val n = swings.size - first; val s = slot()
        val bw = (s * 0.6f).coerceIn(4 * d, 16 * d)
        for (k in 0 until n) {
            val i = first + k; val sw = swings[i]
            val x = left + s * (k + 0.5f)
            val rect = RectF(x - bw / 2, y(sw.ratio), x + bw / 2, y(lo))
            val b = band(sw.ratio, min, max)
            val sel = i == selected
            p.color = when {
                b == Band.GOOD -> P.DEEP
                b == Band.NEAR -> P.GREEN
                else -> P.RED
            }
            if (b == Band.OUT && !sel) {
                // out of range: hatched, like a warning
                p.alpha = 45; c.drawRoundRect(rect, bw / 2, bw / 2, p); p.alpha = 255
                c.save(); val clip = Path().apply { addRoundRect(rect, bw / 2, bw / 2, Path.Direction.CW) }; c.clipPath(clip)
                p.strokeWidth = 1.6f * d; p.style = Paint.Style.STROKE
                var yy = rect.top - bw
                while (yy < rect.bottom + bw) { c.drawLine(rect.left, yy + bw, rect.right, yy, p); yy += 5 * d }
                c.restore(); p.style = Paint.Style.FILL
            } else {
                if (selected >= 0 && !sel) p.alpha = 150
                c.drawRoundRect(rect, bw / 2, bw / 2, p); p.alpha = 255
            }
            if (sel) {
                // bubble with the ratio above the selected bar
                val label = String.format(es, "%.2f", sw.ratio)
                p.textSize = 11 * d; p.typeface = BOLD; p.textAlign = Paint.Align.CENTER
                val tw = p.measureText(label) + 12 * d
                val by = rect.top - 8 * d
                val bx = x.coerceIn(left + tw / 2, width - tw / 2 - 2 * d)
                val bub = RectF(bx - tw / 2, by - 20 * d, bx + tw / 2, by)
                p.color = P.INK; c.drawRoundRect(bub, 10 * d, 10 * d, p)
                p.color = Color.WHITE; c.drawText(label, bx, by - 6 * d, p)
            }
            if ((i + 1) % 5 == 0 || i == first) {
                p.color = P.MUTED; p.textSize = 10 * d; p.typeface = MEDIUM; p.textAlign = Paint.Align.CENTER
                c.drawText("${i + 1}", x, height - 6 * d, p)
            }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP && swings.isNotEmpty()) {
            val k = ((e.x - left) / slot()).toInt().coerceIn(0, swings.size - first - 1)
            onSelect(first + k)
        }
        return true
    }
}

/**
 * Rotation speed through one swing, on a time axis centred on impact: backswing filled blue, downswing
 * violet, and the player's average swing dashed behind it (the "benchmark").
 */
class TraceView(ctx: Context) : View(ctx) {
    var raw: Raw? = null
    var swing: Swing? = null
    /** Average speed of the player's swings, sampled every 10 ms from [avgFrom] ms (relative to impact). */
    var avg: DoubleArray? = null
    var avgFrom = -2000.0
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = ctx.resources.displayMetrics.density

    private fun smoothPath(xs: List<Float>, ys: List<Float>): Path {
        val path = Path()
        if (xs.isEmpty()) return path
        path.moveTo(xs[0], ys[0])
        for (i in 1 until xs.size) {
            val mx = (xs[i - 1] + xs[i]) / 2; val my = (ys[i - 1] + ys[i]) / 2
            path.quadTo(xs[i - 1], ys[i - 1], mx, my)
        }
        path.lineTo(xs.last(), ys.last())
        return path
    }

    override fun onDraw(c: Canvas) {
        val r = raw; val s = swing
        val left = 36 * d; val right = 8 * d; val top = 10 * d; val bottom = 26 * d
        val h = height - top - bottom
        if (r == null || s == null || r.t.size < 2) {
            p.color = P.MUTED; p.textSize = 13 * d; p.textAlign = Paint.Align.CENTER; p.typeface = MEDIUM
            c.drawText("Sin datos crudos para este swing (el reloj guarda los últimos 30)", width / 2f, height / 2f, p)
            return
        }
        val iImp = r.mag.indices.maxBy { r.mag[it] }
        val tImp = r.t[iImp]
        val from = -(s.backMs + s.downMs + 250.0); val to = 450.0
        fun x(rel: Double) = (left + (rel - from) / (to - from) * (width - left - right)).toFloat()
        val mx = maxOf(r.mag.max(), avg?.filter { !it.isNaN() }?.maxOrNull() ?: 0.0, 500.0)
        val scaleTop = Math.ceil(mx / 500) * 500
        fun y(v: Double) = (top + h - v / scaleTop * h).toFloat()

        // grid
        p.textSize = 10 * d; p.typeface = MEDIUM; p.textAlign = Paint.Align.RIGHT
        var g = 0.0
        while (g <= scaleTop) {
            p.color = P.LINE; p.strokeWidth = 1f; p.pathEffect = DashPathEffect(floatArrayOf(2 * d, 3 * d), 0f)
            c.drawLine(left, y(g), width - right, y(g), p); p.pathEffect = null
            p.color = P.MUTED; c.drawText(if (g == 0.0) "0" else "${g.toInt()}", left - 6 * d, y(g) + 3.5f * d, p)
            g += 500
        }

        val idx = r.t.indices.filter { r.t[it] - tImp in from..to }
        val xs = idx.map { x(r.t[it] - tImp) }
        val tTop = -s.downMs.toDouble(); val tStart = -(s.backMs + s.downMs).toDouble()

        // phase fills under the curve
        fun fill(a: Double, b: Double, col: Int) {
            val sel = idx.filter { r.t[it] - tImp in a..b }
            if (sel.size < 2) return
            val path = smoothPath(sel.map { x(r.t[it] - tImp) }, sel.map { y(r.mag[it]) })
            path.lineTo(x(r.t[sel.last()] - tImp), y(0.0)); path.lineTo(x(r.t[sel.first()] - tImp), y(0.0)); path.close()
            p.style = Paint.Style.FILL
            p.color = Color.argb(70, Color.red(col), Color.green(col), Color.blue(col))
            c.drawPath(path, p)
        }
        fill(tStart, tTop, P.BLUE); fill(tTop, 0.0, P.VIOLET)

        // the player's average swing, dashed
        avg?.let { a ->
            val ax = ArrayList<Float>(); val ay = ArrayList<Float>()
            for (k in a.indices) { val rel = avgFrom + k * 10; if (rel in from..to && !a[k].isNaN()) { ax.add(x(rel)); ay.add(y(a[k])) } }
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.3f * d; p.color = Color.argb(190, 40, 62, 72); p.strokeCap = Paint.Cap.ROUND
            p.pathEffect = DashPathEffect(floatArrayOf(4 * d, 4 * d), 0f)
            c.drawPath(smoothPath(ax, ay), p); p.pathEffect = null
        }
        // this swing: a fine line with a soft halo, lightly smoothed for display
        val sm = idx.indices.map { k -> val a = maxOf(0, k - 1); val b = minOf(idx.lastIndex, k + 1); (a..b).map { r.mag[idx[it]] }.average() }
        val line = smoothPath(xs, sm.map { y(it) })
        p.style = Paint.Style.STROKE; p.strokeJoin = Paint.Join.ROUND; p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = 6f * d; p.color = Color.argb(40, 20, 120, 110); c.drawPath(line, p)
        p.strokeWidth = 1.7f * d; p.color = Color.rgb(16, 104, 96); c.drawPath(line, p)

        // phase marks
        p.textAlign = Paint.Align.CENTER; p.typeface = BOLD; p.textSize = 10 * d; p.letterSpacing = 0.08f
        for ((t, label) in listOf(tStart to "INICIO", tTop to "TOP", 0.0 to "IMPACTO")) {
            p.style = Paint.Style.FILL; p.color = Color.argb(70, 18, 33, 24)
            c.drawRect(x(t) - 0.6f * d, top, x(t) + 0.6f * d, top + h, p)
            p.color = P.MUTED
            c.drawText(label, x(t).coerceIn(left + 22 * d, width - right - 26 * d), height - 8 * d, p)
        }
        p.letterSpacing = 0f
    }
}

/**
 * Face angle of each putt as a bar from the square line: up closed, down open, with the ±1° band.
 * Tap one to open it.
 */
/** One bar per putt, + up / − down: the face by default, or the path ([path] = true). */
class FaceChart(ctx: Context) : View(ctx) {
    var putts: List<Putt> = emptyList(); set(v) { field = v; invalidate() }
    var path = false; set(v) { field = v; invalidate() }
    private fun value(pt: Putt) = if (path) pt.pathDeg else pt.faceDeg
    private fun bandOf(v: Double) = if (path) pathBand(v) else faceBand(v)
    var selected = -1; set(v) { field = v; invalidate() }
    var onSelect: (Int) -> Unit = {}
    private val shown = 30
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = ctx.resources.displayMetrics.density
    private val lim get() = if (path) 8.0 else 4.0
    private val good get() = if (path) 2.0 else 1.0
    private val left get() = 34 * d
    private val right get() = 6 * d
    private val first get() = (putts.size - shown).coerceAtLeast(0)
    private fun slot() = (width - left - right) / maxOf(1, putts.size - first)

    override fun onDraw(c: Canvas) {
        val top = 26 * d; val bottom = 22 * d
        val h = height - top - bottom
        fun y(v: Double) = top + ((lim - v.coerceIn(-lim, lim)) / (2 * lim) * h).toFloat()
        p.style = Paint.Style.FILL; p.color = Color.argb(110, 205, 238, 214)
        c.drawRoundRect(RectF(left, y(good), width - right, y(-good)), 8 * d, 8 * d, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.2f * d; p.color = Color.argb(160, 18, 33, 24)
        c.drawLine(left, y(0.0), width - right, y(0.0), p)
        p.style = Paint.Style.FILL; p.textSize = 10.5f * d; p.typeface = MEDIUM; p.textAlign = Paint.Align.RIGHT; p.color = P.MUTED
        for (v in if (path) listOf(-6.0, -2.0, 2.0, 6.0) else listOf(-3.0, -1.0, 1.0, 3.0)) c.drawText(String.format(es, "%+.0f°", v), left - 6 * d, y(v) + 4 * d, p)
        p.textAlign = Paint.Align.LEFT; p.textSize = 10 * d
        c.drawText(if (path) "fuera-dentro" else "cerrada", left + 4 * d, top - 8 * d, p)
        c.drawText(if (path) "dentro-fuera" else "abierta", left + 4 * d, height - 8 * d, p)
        if (putts.isEmpty()) return
        val n = putts.size - first; val s = slot()
        val bw = (s * 0.6f).coerceIn(4 * d, 16 * d)
        for (k in 0 until n) {
            val i = first + k; val pt = putts[i]; val v = value(pt)
            if (v.isNaN()) continue
            val x = left + s * (k + 0.5f)
            val a = y(v); val z = y(0.0)
            val rect = RectF(x - bw / 2, minOf(a, z) - 1.5f * d, x + bw / 2, maxOf(a, z) + 1.5f * d)
            p.color = when (bandOf(v)) { Band.GOOD -> P.DEEP; Band.NEAR -> P.AMBER; Band.OUT -> P.RED }
            if (selected >= 0 && i != selected) p.alpha = 140
            c.drawRoundRect(rect, bw / 2, bw / 2, p); p.alpha = 255
            if (i == selected) {
                val label = String.format(es, "%+.1f°", v)
                p.textSize = 11 * d; p.typeface = BOLD; p.textAlign = Paint.Align.CENTER
                val tw = p.measureText(label) + 12 * d
                val up = v >= 0
                val by = if (up) rect.top - 6 * d else rect.bottom + 26 * d
                val bx = x.coerceIn(left + tw / 2, width - tw / 2 - 2 * d)
                p.color = P.INK; c.drawRoundRect(RectF(bx - tw / 2, by - 20 * d, bx + tw / 2, by), 10 * d, 10 * d, p)
                p.color = Color.WHITE; c.drawText(label, bx, by - 6 * d, p)
            }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP && putts.isNotEmpty()) {
            val k = ((e.x - left) / slot()).toInt().coerceIn(0, putts.size - first - 1)
            onSelect(first + k)
        }
        return true
    }
}

/**
 * One putt seen from above, target up: the square line, the face (angle ×4) and the path arrow (×4).
 * Face + closed and path + out-to-in both turn to the left, as in the numbers.
 */
class TopView(ctx: Context) : View(ctx) {
    var face = 0.0; var path = Double.NaN
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = ctx.resources.displayMetrics.density

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f + 6 * d; val len = minOf(width * 0.32f, 120 * d)
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
        // target line
        p.color = Color.argb(70, 18, 33, 24); p.strokeWidth = 1.2f * d
        p.pathEffect = android.graphics.DashPathEffect(floatArrayOf(5 * d, 5 * d), 0f)
        c.drawLine(cx, 8 * d, cx, height - 8 * d, p); p.pathEffect = null
        c.drawLine(cx - len, cy, cx + len, cy, p)
        // face
        val fa = Math.toRadians((face * 4).coerceIn(-30.0, 30.0))
        p.color = bandColor(faceBand(face)); p.strokeWidth = 5 * d
        c.drawLine(cx - len * cos(fa).toFloat(), cy + len * sin(fa).toFloat(), cx + len * cos(fa).toFloat(), cy - len * sin(fa).toFloat(), p)
        // path
        if (!path.isNaN()) {
            val pa = Math.toRadians((path * 4).coerceIn(-40.0, 40.0)); val r = cy - 14 * d
            val dx = (-r * sin(pa)).toFloat(); val dy = (-r * cos(pa)).toFloat()
            p.color = P.INK; p.strokeWidth = 2.5f * d
            c.drawLine(cx - dx * 0.8f, cy - dy * 0.8f, cx + dx, cy + dy, p)
            val back = Math.PI / 2 - pa
            for (s in listOf(-0.45, 0.45)) c.drawLine(cx + dx, cy + dy, cx + dx + (10 * d * cos(back + s)).toFloat(), cy + dy + (10 * d * sin(back + s)).toFloat(), p)
        }
        p.style = Paint.Style.FILL; p.textSize = 10 * d; p.color = P.MUTED; p.textAlign = Paint.Align.RIGHT
        c.drawText("visto desde arriba · ángulos ×4", width - 4 * d, height - 4 * d, p)
        p.textAlign = Paint.Align.LEFT
        c.drawText("objetivo ↑", 4 * d, 14 * d, p)
    }
}

/**
 * The head seen from above as the golfer sees it (target to the left for a right-hander, feet at the
 * bottom), on a 5 cm grid: backswing grey, through the ball
 * in the path colour, the face at impact (×4). Plays back when shown and when touched.
 */
class HeadTraceView(ctx: Context) : View(ctx) {
    var trace: Trace? = null; set(v) { field = v; start = System.currentTimeMillis(); invalidate() }
    var face = 0.0; var path = Double.NaN
    private var start = 0L
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = ctx.resources.displayMetrics.density

    /** The whole stroke at once, no playback. */
    fun showAll() { start = 0L; invalidate() }

    override fun onDraw(c: Canvas) {
        val tr = trace ?: return
        val box = RectF(8 * d, 18 * d, width - 8 * d, height - 18 * d)
        val dir = if (tr.leftHanded) 1.0 else -1.0 // screen x of "towards the target"
        val lo = minOf(tr.along.minOf { it * dir }, -0.05); val hi = maxOf(tr.along.maxOf { it * dir }, 0.05)
        val k = box.width() / (hi - lo).toFloat()
        val x0 = box.left - lo.toFloat() * k; val y0 = box.centerY()
        fun px(i: Int) = x0 + (tr.along[i] * dir).toFloat() * k
        // + side (out-to-in) moves towards the golfer, who stands below
        fun py(i: Int) = (y0 + tr.side[i] * 2 * k).toFloat().coerceIn(box.top, box.bottom)
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = 1 * d; p.color = Color.argb(28, 18, 33, 24)
        val cell = 0.05f * k
        var gx = x0; while (gx > box.left) gx -= cell
        while (gx <= box.right) { if (gx >= box.left) c.drawLine(gx, box.top, gx, box.bottom, p); gx += cell }
        var gy = y0; while (gy > box.top) gy -= cell
        while (gy <= box.bottom) { if (gy >= box.top) c.drawLine(box.left, gy, box.right, gy, p); gy += cell }
        p.color = Color.argb(90, 18, 33, 24); p.strokeWidth = 1.2f * d
        p.pathEffect = DashPathEffect(floatArrayOf(5 * d, 5 * d), 0f); c.drawLine(box.left, y0, box.right, y0, p); p.pathEffect = null
        val n = tr.along.size
        val shown = (((System.currentTimeMillis() - start) / 1500f).coerceIn(0f, 1f) * (n - 1)).toInt()
        val through = bandColor(if (path.isNaN()) Band.GOOD else pathBand(path))
        p.strokeWidth = 4 * d
        for (i in 1..shown) {
            p.color = when { i <= tr.top -> Color.argb(120, 18, 33, 24); i <= tr.impact -> through
                else -> Color.argb(110, Color.red(through), Color.green(through), Color.blue(through)) }
            c.drawLine(px(i - 1), py(i - 1), px(i), py(i), p)
        }
        val hit = shown >= tr.impact
        val fx = if (hit) px(tr.impact) else x0; val fy = if (hit) py(tr.impact) else y0
        val fa = if (hit) Math.toRadians((face * 4).coerceIn(-30.0, 30.0)) else 0.0
        val h = 16 * d
        p.color = P.INK; p.strokeWidth = 5 * d
        c.drawLine(fx + (h * sin(fa)).toFloat(), fy + (h * cos(fa)).toFloat(), fx - (h * sin(fa)).toFloat(), fy - (h * cos(fa)).toFloat(), p)
        p.style = Paint.Style.FILL; p.textSize = 10 * d; p.color = P.MUTED
        val (l, r) = if (tr.leftHanded) "cuadrícula 5 cm" to "objetivo →" else "← objetivo" to "cuadrícula 5 cm"
        p.textAlign = Paint.Align.LEFT; c.drawText(l, 8 * d, 12 * d, p)
        p.textAlign = Paint.Align.RIGHT; c.drawText(r, width - 8 * d, 12 * d, p)
        if (shown < n - 1) postInvalidateOnAnimation()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP) { start = System.currentTimeMillis(); invalidate() }
        return true
    }
}

/** Distance per club: a bar to the average and a thin line from the shortest to the longest shot. */
class ClubChart(ctx: android.content.Context) : View(ctx) {
    var stats: List<ClubStat> = emptyList(); set(v) { field = v; requestLayout(); invalidate() }
    private val d = resources.displayMetrics.density
    private val rowH = 30 * d
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = P.INK; textSize = 13 * d; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val value = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = P.INK; textSize = 13 * d; typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD) }
    private val muted = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = P.MUTED; textSize = 10.5f * d }
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = P.GREEN }
    private val range = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = P.DEEP; strokeWidth = 2 * d; strokeCap = Paint.Cap.ROUND }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = P.LINE; strokeWidth = 1 * d }

    override fun onMeasure(w: Int, h: Int) =
        setMeasuredDimension(MeasureSpec.getSize(w), (stats.size * rowH + 18 * d).toInt())

    override fun onDraw(c: Canvas) {
        if (stats.isEmpty()) return
        val left = 78 * d; val right = width - 70 * d
        val top = (stats.maxOf { it.max }.coerceAtLeast(50) + 24) / 25 * 25   // round up to 25 m
        fun x(m: Int) = left + (right - left) * m / top
        val step = if (top > 150) 50 else 25
        for (m in 0..top step step) {
            c.drawLine(x(m), 0f, x(m), stats.size * rowH, grid)
            c.drawText("$m", x(m) - muted.measureText("$m") / 2, stats.size * rowH + 13 * d, muted)
        }
        stats.forEachIndexed { i, s ->
            val cy = i * rowH + rowH / 2
            c.drawText(s.club, 0f, cy + 5 * d, label)
            c.drawRoundRect(left, cy - 7 * d, x(s.avg), cy + 7 * d, 7 * d, 7 * d, bar)
            if (s.n > 1) c.drawLine(x(s.min), cy, x(s.max), cy, range)
            c.drawText("${s.avg} m", right + 8 * d, cy + 2 * d, value)
            c.drawText(if (s.n == 1) "1 golpe" else "${s.n} golpes", right + 8 * d, cy + 13 * d, muted)
        }
    }
}
