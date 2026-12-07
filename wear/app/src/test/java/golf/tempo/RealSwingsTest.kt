package golf.tempo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Replays gyroscope recordings from a real range session (Galaxy Watch4, 100 Hz) through the detector.
 * Each recording starts at the detected movement; stillness is added before and after.
 */
class RealSwingsTest {
    private data class Rec(val ts: Long, val wasRejected: String?, val rows: List<DoubleArray>)

    private fun recordings(): List<Rec> {
        val lines = javaClass.classLoader!!.getResourceAsStream("swings_2026-12-07.csv")!!.bufferedReader().readLines().drop(1)
        return lines.map { it.split(",") }.groupBy { it[0].toLong() to it[1] }.map { (k, v) ->
            Rec(k.first, k.second.ifBlank { null }, v.map { f -> doubleArrayOf(f[2].toDouble(), f[3].toDouble(), f[4].toDouble(), f[5].toDouble()) })
        }
    }

    private fun replay(rows: List<DoubleArray>): Pair<Swing?, Rejected?> {
        var sw: Swing? = null; var rj: Rejected? = null
        val d = SwingDetector(onSwing = { sw = it }, onReject = { rj = it })
        val t0 = rows.first()[0]
        var t = t0 - 1000
        while (t < t0) { d.feed(t, 2.0, 1.0, 1.0); t += 10 }
        rows.forEach { d.feed(it[0], it[1], it[2], it[3]) }
        t = rows.last()[0] + 10
        repeat(150) { d.feed(t, 2.0, 1.0, 1.0); t += 10 }
        return sw to rj
    }

    @Test fun fullSwingsAreMeasuredAndPracticeMovesIgnored() {
        val recs = recordings()
        // Small movements (peak under 600 °/s) at 20:00:55, 20:01:12, 20:01:46 and 20:10:29 local time.
        val practice = setOf(1796670055586L, 1796670072936L, 1796670106405L, 1796670629463L)
        var swings = 0
        for (r in recs) {
            val (sw, rj) = replay(r.rows)
            val isPractice = practice.any { kotlin.math.abs(it - r.ts) < 1 }
            println("${r.ts} was=${r.wasRejected ?: "OK"} now=" + (sw?.let { String.format("%d/%d %.2f", it.backMs, it.downMs, it.ratio) } ?: rj?.reason))
            if (isPractice) assertTrue("practice move counted at ${r.ts}", sw == null)
            else {
                assertTrue("swing lost at ${r.ts}: ${rj?.reason}", sw != null)
                // Takeaway ignores the forward press: every backswing in this session was 0.8-1.1 s.
                assertTrue("back ${sw!!.backMs} at ${r.ts}", sw.backMs in 750..1100)
                assertTrue("down ${sw.downMs} at ${r.ts}", sw.downMs in 300..450)
                swings++
            }
        }
        assertEquals(26, swings)
    }
}
