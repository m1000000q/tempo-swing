package golf.tempo.phone

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * Frosted card: translucent fill and a hairline border that is bright at the top-left and fades out
 * towards the bottom-right, like light catching the edge of glass (no solid outline).
 */
class GlassDrawable(private val fill: Int, private val radius: Float, private val edge: Float, private val dark: Boolean = false) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    override fun draw(c: Canvas) {
        r.set(bounds); r.inset(edge / 2, edge / 2)
        p.style = Paint.Style.FILL; p.shader = null; p.color = fill
        c.drawRoundRect(r, radius, radius, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = edge
        val hi = if (dark) 0.35f else 0.85f
        try {
            p.shader = LinearGradient(r.left, r.top, r.right, r.bottom,
                Color.pack(1f, 1f, 1f, hi), Color.pack(1f, 1f, 1f, 0f), Shader.TileMode.CLAMP)
        } catch (_: Exception) {
            p.shader = null; p.color = Color.argb((hi * 90).toInt(), 255, 255, 255)
        }
        c.drawRoundRect(r, radius, radius, p)
        p.shader = null
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
