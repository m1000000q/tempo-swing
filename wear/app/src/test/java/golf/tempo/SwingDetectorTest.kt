package golf.tempo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class SwingDetectorTest {
    /** Feeds magnitude-only samples (the old single-axis path). */
    private fun runMag(samples: List<Double>, hz: Double = 200.0): Swing? {
        var got: Swing? = null
        val d = SwingDetector(onSwing = { got = it })
        var t = 0.0
        for (g in samples) { d.feed(t, g); t += 1000 / hz }
        return got
    }

    private fun synthMag(backMs: Double, downMs: Double, hz: Double = 200.0, seed: Int = 1): List<Double> {
        val rnd = Random(seed); val dt = 1000 / hz; val out = ArrayList<Double>()
        fun n() = rnd.nextDouble() * 6
        var x = 0.0
        while (x < 1000) { out.add(3 + n() * .6); x += dt }
        x = 0.0; while (x < backMs) { out.add(20 + 380 * sin(PI * x / backMs).pow(.8) + n()); x += dt }
        x = 0.0; while (x < downMs) { out.add(20 + 1800 * (x / downMs).pow(1.5) + n() * 4); x += dt }
        x = 0.0; while (x < 500) { out.add(1820 * exp(-x / 120) + n()); x += dt }
        x = 0.0; while (x < 900) { out.add(3 + n() * .6); x += dt }
        return out
    }

    /**
     * 3-axis swing: up rotates about axis A, down rotates about -A, plus a sideways component that
     * peaks at the transition (so the slowest moment is NOT the true top) and an optional pause.
     * Returns gyro samples (t, x, y, z) and accel samples (t, |a|) with a strike at impact.
     */
    private fun synth3(backMs: Double, downMs: Double, pauseMs: Double = 0.0, strikeBeforePeakMs: Double? = null,
                       hz: Double = 200.0, seed: Int = 2): Pair<List<DoubleArray>, List<DoubleArray>> {
        val rnd = Random(seed); val dt = 1000 / hz
        val a = doubleArrayOf(0.8, 0.5, 0.33).let { v -> val l = sqrt(v.sumOf { it * it }); v.map { it / l } }
        val side = doubleArrayOf(-0.5, 0.8, 0.0).let { v -> val l = sqrt(v.sumOf { it * it }); v.map { it / l } }
        val gyro = ArrayList<DoubleArray>(); val acc = ArrayList<DoubleArray>()
        var t = 0.0
        fun n() = (rnd.nextDouble() - .5) * 4
        fun add(w: Double, s: Double) {
            gyro.add(doubleArrayOf(t, a[0] * w + side[0] * s + n(), a[1] * w + side[1] * s + n(), a[2] * w + side[2] * s + n()))
            acc.add(doubleArrayOf(t, 9.8 + w.let { kotlin.math.abs(it) } * 0.05 + n())); t += dt
        }
        var x = 0.0
        while (x < 1000) { add(0.0, 0.0); x += dt }
        x = 0.0; while (x < backMs) { val u = x / backMs; add(300 * sin(PI * u).pow(.7), 60 * u * u); x += dt }
        x = 0.0; while (x < pauseMs) { add(0.0, 60.0); x += dt }
        x = 0.0; while (x < downMs) { val u = x / downMs; add(-1700 * u.pow(1.5), 60 * (1 - u)); x += dt }
        val impactT = t
        x = 0.0; while (x < 500) { add(-1700 * exp(-x / 110), 0.0); x += dt }
        x = 0.0; while (x < 900) { add(0.0, 0.0); x += dt }
        strikeBeforePeakMs?.let { sb -> acc.filter { kotlin.math.abs(it[0] - (impactT - sb)) < dt / 2 }.forEach { it[1] += 150.0 } }
        return gyro to acc
    }

    private fun run3(data: Pair<List<DoubleArray>, List<DoubleArray>>): Swing? {
        var got: Swing? = null
        val d = SwingDetector(onSwing = { got = it })
        val (g, a) = data
        for (i in g.indices) { d.feedAccel(a[i][0], a[i][1], 0.0, 0.0); d.feed(g[i][0], g[i][1], g[i][2], g[i][3]) }
        return got
    }

    @Test fun magnitudeOnlyStillWorks() {
        for ((b, d) in listOf(700.0 to 233.0, 800.0 to 267.0, 900.0 to 300.0, 1000.0 to 250.0)) {
            for (hz in listOf(50.0, 100.0, 200.0)) {
                val sw = runMag(synthMag(b, d, hz), hz)
                assertNotNull("no swing for $b/$d @$hz", sw)
                assertEquals(b, sw!!.backMs.toDouble(), 20.0 + 1000 / hz)
                assertEquals(d, sw.downMs.toDouble(), 20.0 + 1000 / hz)
                assertFalse("magnitude only cannot see the reversal", sw.topClear)
            }
        }
    }

    @Test fun topFromRotationReversalIsPrecise() {
        for ((b, d) in listOf(700.0 to 233.0, 850.0 to 280.0, 1000.0 to 320.0)) {
            val sw = run3(synth3(b, d))
            assertNotNull(sw); sw!!
            assertTrue("top should come from the reversal", sw.topClear)
            assertEquals("back $b/$d", b, sw.backMs.toDouble(), 12.0)
            assertEquals("down $b/$d", d, sw.downMs.toDouble(), 12.0)
        }
    }

    @Test fun pauseAtTopCountsAsBackswing() {
        // With a 120 ms pause the reversal happens when the downswing starts.
        val sw = run3(synth3(800.0, 270.0, pauseMs = 120.0))!!
        assertEquals(920.0, sw.backMs.toDouble(), 20.0)
        assertEquals(270.0, sw.downMs.toDouble(), 20.0)
    }

    @Test fun impactFromAccelerometerStrike() {
        val sw = run3(synth3(800.0, 270.0, strikeBeforePeakMs = 15.0))!!
        assertTrue(sw.impactByAccel)
        assertEquals(255.0, sw.downMs.toDouble(), 12.0)
        val practice = run3(synth3(800.0, 270.0))!!
        assertFalse("no ball, no strike", practice.impactByAccel)
    }

    @Test fun ignoresWaggleAndWalking() {
        val s = ArrayList<Double>()
        repeat(200) { s.add(4.0) }
        for (i in 0 until 60) s.add(150 * sin(PI * i / 60))
        repeat(400) { s.add(4.0) }
        assertNull(runMag(s))
        // Walking: constant arm swing, never still.
        val walk = (0 until 2000).map { 60 + 50 * sin(2 * PI * it / 110.0) }
        assertNull(runMag(walk))
    }

    @Test fun bandsAndVerdicts() {
        assertEquals(Band.GOOD, band(3.0, 2.5, 3.5))
        assertEquals(Band.NEAR, band(2.6, 2.5, 3.5))
        assertEquals(Band.NEAR, band(3.4, 2.5, 3.5))
        assertEquals(Band.FAST_DOWN, band(3.8, 2.5, 3.5))
        assertEquals(Band.SLOW_DOWN, band(2.1, 2.5, 3.5))
        assertEquals("Bajada rápida para tu subida", verdict(Swing(900, 220, 1500)))
        assertEquals("Bajada lenta para tu subida", verdict(Swing(1160, 510, 1500)))
    }

    @Test fun causeComparesEachHalfWithTheUsualTimes() {
        val usual = List(10) { Swing(900, 340, 1500) } // 2.6:1
        // Ratio 4.2: backswing 1430 (+530) with the usual downswing -> the backswing was slow.
        assertEquals("Subida lenta +530 ms", cause(Swing(1430, 340, 1500), usual)!!.short())
        // Ratio 3.9: usual backswing, downswing 230 (-110) -> quick downswing.
        assertEquals("Bajada rápida −110 ms", cause(Swing(900, 230, 1500), usual)!!.short())
        // Ratio 2.0: backswing 700 (-200) -> rushed backswing.
        assertEquals("Subida apurada −200 ms", cause(Swing(700, 350, 1500), usual)!!.short())
        // Ratio 2.1: usual backswing, downswing 420 (+80) -> slow downswing.
        assertEquals("Bajada lenta +80 ms", cause(Swing(900, 420, 1500), usual)!!.short())
        // In range: nothing to explain.
        assertEquals(null, cause(Swing(900, 300, 1500), usual))
        // Too few earlier swings: compared with a typical swing (850 / 300 ms).
        assertEquals(false, cause(Swing(900, 400, 1500), usual.take(2))!!.usual)
    }
}
