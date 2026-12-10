package golf.tempo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * Raw data recorded on a Galaxy Watch4 on the grip, 2026-12-10 (100 Hz, 4 s before each detection).
 * 7 were putts; 3 were a jolt when grabbing the putter, a tap and settling the putter.
 */
class RealPuttsTest {
    @Test fun keepsPuttsAndDropsJolts() {
        val rows = File("src/test/resources/putts_2026-12-10.csv").readLines().drop(1).map { it.split(",") }
        val byTs = rows.groupBy { it[0].toLong() }.toSortedMap()
        val found = byTs.mapValues { (_, v) ->
            var got: Putt? = null
            val d = PuttDetector(onPutt = { got = it })
            for (r in v) {
                d.feedAccel(r[2].toDouble(), r[3].toDouble(), r[4].toDouble())
                d.feedGyro(r[1].toDouble(), r[5].toDouble(), r[6].toDouble(), r[7].toDouble())
            }
            got
        }
        val jolts = setOf(1796893936328L, 1796928327971L, 1796928358899L)
        for ((ts, p) in found) {
            if (ts in jolts) assertEquals("ts $ts should be dropped", null, p)
            else assertTrue("ts $ts should be a putt", p != null && abs(p.faceDeg) < 5)
        }
        assertEquals(7, found.values.count { it != null })
    }
}

/**
 * Second session, 2026-12-10, filmed from the hole: 5 putts with the face opened on purpose, then 5
 * closed (the video confirms every ball started right / left). The watch kept 2 open and 5 closed.
 */
class RealFaceTest {
    @Test fun openIsNegativeClosedIsPositive() {
        val rows = File("src/test/resources/putts_2026-12-10_cara.csv").readLines().drop(1).map { it.split(",") }
        val faces = rows.groupBy { it[0].toLong() }.toSortedMap().values.map { v ->
            var got: Putt? = null
            val d = PuttDetector(onPutt = { got = it })
            for (r in v) {
                d.feedAccel(r[2].toDouble(), r[3].toDouble(), r[4].toDouble())
                d.feedGyro(r[1].toDouble(), r[5].toDouble(), r[6].toDouble(), r[7].toDouble())
            }
            got!!.faceDeg
        }
        assertEquals(7, faces.size)
        faces.take(2).forEach { assertTrue("open: $it", it < -2) }
        faces.drop(2).forEach { assertTrue("closed: $it", it > 2) }
    }
}
