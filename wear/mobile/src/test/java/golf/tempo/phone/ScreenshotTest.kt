package golf.tempo.phone

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renders the main screen with a real range session, for a look at the design (written to build/screens). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h915dp-xxhdpi")
class ScreenshotTest {
    @Test fun mainScreen() {
        val rows = File("../app/src/test/resources/swings_2026-12-07.csv").readLines().drop(1).map { it.split(",") }
        val raws = rows.groupBy { it[0].toLong() to it[1] }.map { (k, v) ->
            parseRaw(k.first, k.second.ifBlank { null }, "t,x,y,z\n" + v.joinToString("\n") { it.drop(2).joinToString(",") })!!
        }.associateBy { it.ts }
        // ratios as v0.9 measures this session, linked to the recordings of the accepted swings
        val measured = listOf(865 to 365, 959 to 342, 949 to 342, 885 to 336, 880 to 351, 971 to 350, 857 to 334, 1002 to 339,
            931 to 370, 941 to 370, 1029 to 371, 962 to 369, 915 to 365, 850 to 400, 888 to 353, 867 to 334, 910 to 330,
            876 to 335, 832 to 338, 856 to 354, 830 to 350, 886 to 354, 1430 to 340, 931 to 340, 908 to 363, 946 to 384)
        val ok = raws.values.filter { it.rejected == null || it.rejected == "Bajada muy larga" }.sortedBy { it.ts }
            .filter { r -> r.mag.max() > 1000 }
        val swings = measured.mapIndexed { i, (b, dn) -> Swing(b, dn, ok.getOrNull(i)?.mag?.max()?.toInt() ?: 1500, true, i % 3 != 0, ok.getOrNull(i)?.ts ?: 0) }
        val raws2 = raws.mapValues { (_, r) -> if (r.rejected == "Bajada muy larga") Raw(r.ts, null, r.t, r.x, r.y, r.z, r.csv) else r }
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.show(swings, raws2, 2.5, 3.5, 1796670640011L)
        save(a, "main")
    }

    @Test fun puttScreen() {
        val r = java.util.Random(7)
        val putts = (0 until 18).map { i ->
            val face = r.nextGaussian() * 1.2 + 0.3
            val back = 600 + r.nextInt(150); val down = (back / (1.8 + r.nextDouble() * 0.6)).toInt()
            Putt(face, back.toDouble() / down, 0.8 + r.nextDouble() * 0.6, 8 + r.nextDouble() * 8, back, down, 1796670640011L + i * 30_000L,
                1.2 + r.nextGaussian() * 1.8)
        }
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        // the last one with a real trace (Galaxy Watch4, 2026-12-10)
        val tr = Trace.parse(File("src/test/resources/trace_2026-12-10.txt").readText().trim())!!
        a.showPutts(putts, 1796670640011L, mapOf(putts.last().ts to tr))
        save(a, "putt")
    }

    private fun save(a: MainActivity, name: String) {
        val root = a.window.decorView as ViewGroup
        val content = (a.findViewById<ViewGroup>(android.R.id.content)).getChildAt(0) as ViewGroup
        val inner = (content.getChildAt(1) as ViewGroup).getChildAt(0) // the scrolling column
        val w = root.width.takeIf { it > 0 } ?: 1233
        inner.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        inner.layout(0, 0, inner.measuredWidth, inner.measuredHeight)
        val bmp = Bitmap.createBitmap(inner.measuredWidth, inner.measuredHeight, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        // the app keeps the background fixed behind the scroll; here it is stretched to the whole page
        val g = grainyGradient(w / 2, 2400 / 2)
        c.drawBitmap(Bitmap.createScaledBitmap(g, bmp.width, bmp.height, true), 0f, 0f, null)
        c.drawBitmap(grainyGrainOnly(bmp.width, bmp.height), 0f, 0f, null)
        inner.draw(c)
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
