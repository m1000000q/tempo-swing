package golf.tempo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renders the putt screen on a round 454 px watch, for a look (written to build/screens). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class PuttScreenshotTest {
    private fun save(v: View, name: String) {
        val s = 454
        v.measure(View.MeasureSpec.makeMeasureSpec(s, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(s, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, s, s)
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun wrist() {
        val putts = listOf(2.1, 1.9, 2.6, 2.0).mapIndexed { i, t -> Putt(Double.NaN, t, 1.1, 10.0 + i, 700, (700 / t).toInt(), i + 1L) }
        val v = PuttScreen(RuntimeEnvironment.getApplication()).apply {
            wrist = true; active = true; state = PuttDetector.State.ARMED; this.putts = putts; last = putts[2]
        }
        save(v, "reloj-muneca")
        save(PuttScreen(RuntimeEnvironment.getApplication()).apply { wrist = true }, "reloj-muneca-inicio")
    }
}
