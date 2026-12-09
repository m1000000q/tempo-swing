package golf.tempo.phone

import android.graphics.Bitmap
import kotlin.math.exp
import kotlin.random.Random

/**
 * Soft blend of a few colour blobs with film grain on top, computed pixel by pixel (no shaders),
 * so it looks the same on every device.
 */
fun grainyGradient(w: Int, h: Int, seed: Int = 7): Bitmap {
    // linear-gradient(to right top, #051937, #004d7a, #008793, #00bf72, #a8eb12)
    val stops = arrayOf(
        intArrayOf(0x05, 0x19, 0x37), intArrayOf(0x00, 0x4d, 0x7a), intArrayOf(0x00, 0x87, 0x93),
        intArrayOf(0x00, 0xbf, 0x72), intArrayOf(0xa8, 0xeb, 0x12),
    )
    val px = IntArray(w * h)
    val rnd = Random(seed)
    val len = w.toDouble() * w + h.toDouble() * h
    for (y in 0 until h) {
        for (x in 0 until w) {
            // position along the diagonal from bottom-left (0) to top-right (1), gently waved so it feels organic
            val base = (x.toDouble() * w + (h - y).toDouble() * h) / len
            val wave = 0.05 * kotlin.math.sin(y * 6.0 / h + x * 3.0 / w) + 0.04 * exp(-(((x - 0.2 * w) / w) * ((x - 0.2 * w) / w) + ((y - 0.3 * h) / h) * ((y - 0.3 * h) / h)) * 18)
            val t = (base + wave).coerceIn(0.0, 1.0) * (stops.size - 1)
            val k = minOf(t.toInt(), stops.size - 2); val f = t - k
            val a = stops[k]; val b = stops[k + 1]
            val n = (rnd.nextDouble() - 0.5) * 12 // soft grain; the fine grain is a separate layer
            val r = (a[0] + (b[0] - a[0]) * f + n).toInt().coerceIn(0, 255)
            val g = (a[1] + (b[1] - a[1]) * f + n).toInt().coerceIn(0, 255)
            val bl = (a[2] + (b[2] - a[2]) * f + n).toInt().coerceIn(0, 255)
            px[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
        }
    }
    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
}

/** Transparent layer of fine grain at full resolution, laid over the (scaled-up) colour blend. */
fun grainyGrainOnly(w: Int, h: Int, seed: Int = 11): Bitmap {
    val rnd = Random(seed)
    val px = IntArray(w * h) {
        val v = rnd.nextInt(256)
        val a = rnd.nextInt(26)
        (a shl 24) or (v shl 16) or (v shl 8) or v
    }
    return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
}
