package golf.tempo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ShotTrackerTest {
    private val o = LatLon(40.4, -3.7)
    /** A point [north] / [east] metres from o. */
    private fun at(north: Double, east: Double = 0.0) =
        LatLon(o.lat + north / 111_320.0, o.lon + east / (111_320.0 * Math.cos(Math.toRadians(o.lat))))

    private val rnd = Random(3)
    private var t = 1_800_000_000_000L

    /** Stand at (n, e) for [secs] seconds, one fix a second with ±3 m noise. */
    private fun stand(tr: ShotTracker, n: Double, e: Double, secs: Int, onGreen: Boolean = false) {
        repeat(secs) { t += 1000; tr.fix(t, at(n + rnd.nextDouble(-3.0, 3.0), e + rnd.nextDouble(-3.0, 3.0)), 4f, onGreen) }
    }

    private fun walk(tr: ShotTracker, from: Pair<Double, Double>, to: Pair<Double, Double>, secs: Int) {
        for (i in 1..secs) {
            val k = i.toDouble() / secs
            t += 1000; tr.fix(t, at(from.first + (to.first - from.first) * k, from.second + (to.second - from.second) * k), 4f, false)
        }
    }

    @Test fun aHoleOfThreeShots() {
        val tr = ShotTracker()
        stand(tr, 0.0, 0.0, 8)
        tr.swing(t, 1, par = 4)
        assertEquals("Driver", tr.open!!.club)
        walk(tr, 0.0 to 0.0, 210.0 to 15.0, 150)
        stand(tr, 210.0, 15.0, 8)
        val first = tr.swing(t, 1, par = 4)!!
        // distance tee -> ball, with ±3 m GPS noise on every fix
        assertEquals(dist(at(0.0), at(210.0, 15.0)), first.metres!!.toDouble(), 4.0)
        walk(tr, 210.0 to 15.0, 335.0 to 5.0, 90)
        stand(tr, 335.0, 5.0, 4, onGreen = true)
        assertTrue(tr.open != null)                 // not still for long enough yet
        stand(tr, 335.0, 5.0, 10, onGreen = true)
        val second = tr.lastClosed()!!
        assertEquals(2, second.n)
        assertEquals(dist(at(210.0, 15.0), at(335.0, 5.0)), second.metres!!.toDouble(), 4.0)
        assertNull(tr.open)
    }

    @Test fun practiceSwingOnlyMovesTheStart() {
        val tr = ShotTracker()
        stand(tr, 0.0, 0.0, 8)
        tr.swing(t, 3, par = 3)
        assertEquals("", tr.open!!.club)            // par 3: no default club
        stand(tr, 1.0, 1.5, 8)
        assertNull(tr.swing(t, 3, par = 3))         // practice swing, then the real one: still one shot
        assertEquals(1, tr.shots.size)
    }

    @Test fun encodeRoundTrip() {
        val l = listOf(Shot(1, 1, at(0.0), 123L, "Driver", at(200.0), true), Shot(1, 2, at(200.0), 456L, "", null, false))
        val back = parseShots(encodeShots(l))
        assertEquals(2, back.size)
        assertEquals(dist(at(0.0), at(200.0)).toInt(), back[0].metres)
        assertEquals("Driver", back[0].club)
        assertNull(back[1].to)
        assertEquals(false, back[1].auto)
        assertEquals(listOf(Triple("Driver", back[0].metres!!, 1)), clubAverages(back))
    }
}
