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

    /** Two rounds of shots measured ball to ball, with clubs. */
    @Test fun shotsScreen() {
        val r = java.util.Random(5)
        val lat0 = 40.45; val lon0 = -3.75
        val typical = mapOf("Driver" to 195, "Madera 3" to 175, "Híbrido" to 160, "Hierro 6" to 140, "Hierro 7" to 130,
            "Hierro 8" to 120, "Hierro 9" to 108, "PW" to 92, "SW" to 60)
        val shots = ArrayList<Shot>()
        for ((day, holes) in listOf(1796670640011L - 7 * 86_400_000L to 9, 1796670640011L to 6)) {
            var t = day
            for (h in 1..holes) {
                val par = listOf(4, 3, 5, 4, 4, 3, 4, 5, 4)[h - 1]
                val clubs = when (par) { 3 -> listOf("Hierro 7"); 5 -> listOf("Driver", "Madera 3", "PW"); else -> listOf("Driver", listOf("Hierro 7", "Hierro 8", "Hierro 9", "Híbrido").random(kotlin.random.Random(h + day.toInt()))) }
                var lat = lat0 + h * 0.004
                clubs.forEachIndexed { i, c ->
                    val m = typical[c]!! + r.nextGaussian() * 12
                    val to = lat + m / 111_320.0
                    shots.add(Shot(h, i + 1, lat, lon0, to, lon0, if (h == 4 && i == 1 && day == 1796670640011L) "" else c, t, true))
                    lat = to; t += 300_000
                }
            }
        }
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.showShots(shots, 1796670640011L + 6 * 900_000L)
        save(a, "golpes")
    }

    /** Discarding a putt on the phone takes it out of the session and survives a restart. */
    @Test fun discardPutt() {
        val putts = (0 until 4).map { Putt(it.toDouble(), 2.0, 1.0, 10.0, 700, 350, 1796670640011L + it * 30_000L) }
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.getSharedPreferences("putt", 0).edit().putStringSet("discarded", setOf(putts[2].ts.toString())).commit()
        val b = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        b.showPutts(putts, 1796670640011L)
        val status = b.findViewById<android.view.View>(android.R.id.content).let { root ->
            fun texts(v: android.view.View): List<String> = if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
                else listOfNotNull((v as? android.widget.TextView)?.text?.toString())
            texts(root)
        }
        org.junit.Assert.assertTrue(status.toString(), status.any { it.contains("3 putts · 1 descartado") })
        org.junit.Assert.assertTrue(status.any { it.startsWith("Recuperar descartados (1)") })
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
