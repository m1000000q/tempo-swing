package golf.tempo.phone

import android.graphics.Bitmap
import kotlin.math.exp
import kotlin.random.Random

/**
 * Soft blend of a few colour blobs with film grain on top, computed pixel by pixel (no shaders),
 * so it looks the same on every device.
 */
fun grainyGradient(w: Int, h: Int, seed: Int = 7): Bitmap {
    // x, y (0..1 of the screen), r, g, b, spread
    val blobs = arrayOf(
        doubleArrayOf(0.05, 0.02, 16.0, 62.0, 48.0, 0.55),    // deep green, top left
        doubleArrayOf(0.95, 0.12, 38.0, 118.0, 108.0, 0.45),  // teal, top right
        doubleArrayOf(0.10, 0.55, 186.0, 92.0, 58.0, 0.40),   // terracotta, left
        doubleArrayOf(0.90, 0.70, 222.0, 168.0, 108.0, 0.42), // apricot, right
        doubleArrayOf(0.30, 1.00, 22.0, 54.0, 72.0, 0.50),    // dusk blue, bottom
    )
    val aspect = h.toDouble() / w
    val px = IntArray(w * h)
    val rnd = Random(seed)
    for (y in 0 until h) {
        val fy = y.toDouble() / h
        for (x in 0 until w) {
            val fx = x.toDouble() / w
            var sr = 0.0; var sg = 0.0; var sb = 0.0; var sw = 0.0
            for (b in blobs) {
                val dx = fx - b[0]; val dy = (fy - b[1]) * aspect * 0.55
                val wt = exp(-(dx * dx + dy * dy) / (b[5] * b[5])) + 1e-6
                sr += b[2] * wt; sg += b[3] * wt; sb += b[4] * wt; sw += wt
            }
            val n = (rnd.nextDouble() - 0.5) * 12 // soft grain; the fine grain is a separate layer
            val r = (sr / sw + n).toInt().coerceIn(0, 255)
            val g = (sg / sw + n).toInt().coerceIn(0, 255)
            val bl = (sb / sw + n).toInt().coerceIn(0, 255)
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
