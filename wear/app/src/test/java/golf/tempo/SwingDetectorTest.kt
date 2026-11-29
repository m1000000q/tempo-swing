package golf.tempo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

class SwingDetectorTest {
    private fun run(samples: List<Double>, hz: Double = 200.0): Swing? {
        var got: Swing? = null
        val d = SwingDetector(onSwing = { got = it })
        var t = 0.0
        for (g in samples) { d.feed(t, g); t += 1000 / hz }
        return got
    }

    private fun synth(backMs: Double, downMs: Double, hz: Double = 200.0, seed: Int = 1): List<Double> {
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

    @Test fun measuresTempoWithin20ms() {
        for ((b, d) in listOf(700.0 to 233.0, 800.0 to 267.0, 900.0 to 300.0, 1000.0 to 250.0, 650.0 to 320.0)) {
            for (hz in listOf(50.0, 100.0, 200.0)) {
                val sw = run(synth(b, d, hz), hz)
                assertNotNull("no swing for $b/$d @$hz", sw)
                assertEquals("back $b/$d @$hz", b, sw!!.backMs.toDouble(), 20.0 + 1000 / hz)
                assertEquals("down $b/$d @$hz", d, sw.downMs.toDouble(), 20.0 + 1000 / hz)
            }
        }
    }

    @Test fun ignoresWaggle() {
        val s = ArrayList<Double>()
        repeat(200) { s.add(4.0) }
        for (i in 0 until 60) s.add(150 * sin(PI * i / 60))
        repeat(400) { s.add(4.0) }
        assertNull(run(s))
    }

    @Test fun verdicts() {
        assertEquals("Ratio de tour", verdict(Swing(810, 270, 1500)))
        assertEquals("Subida apurada", verdict(Swing(500, 250, 1500)))
        assertEquals("Bajada muy brusca", verdict(Swing(850, 200, 1500)))
    }
}
