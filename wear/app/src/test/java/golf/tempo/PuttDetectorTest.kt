package golf.tempo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Simulated putts with a known orientation: the watch strapped to the grip at an arbitrary angle,
 * a pendulum about a horizontal axis and the face turning about the vertical.
 */
class PuttDetectorTest {
    private var lastDetector: PuttDetector? = null

    private fun axisAngle(n: DoubleArray, ang: Double): DoubleArray {
        val s = sin(ang / 2); return doubleArrayOf(cos(ang / 2), n[0] * s, n[1] * s, n[2] * s)
    }

    private fun simulate(hz: Double, back: Double, down: Double, ampDeg: Double, faceDeg: Double,
                         lefty: Boolean = false, seed: Int = 1, shockAfter: Double? = null,
                         pathDeg: Double = 0.0, pathOffset: Double = Double.NaN, wrist: Boolean = false, gyroNoise: Double = 0.01): Putt? {
        val a = Math.toRadians(ampDeg); val phi = Math.toRadians(faceDeg)
        val uTrue = doubleArrayOf(cos(0.7), sin(0.7), 0.0)
        val mount = mul(axisAngle(doubleArrayOf(0.0, 0.0, 1.0), 0.5), axisAngle(doubleArrayOf(1.0, 0.0, 0.0), 1.2))
        val rnd = Random(seed)
        fun noise(s: Double) = s * sqrt(-2 * kotlin.math.ln(rnd.nextDouble().coerceAtLeast(1e-12))) * cos(2 * PI * rnd.nextDouble())
        val gb = doubleArrayOf(0.004, -0.006, 0.003)
        var out: Putt? = null
        val d = PuttDetector(lefty, pathOffset, onPutt = { out = it }).also { it.wrist = wrist }
        lastDetector = d
        val t0 = 1.5; val tTop = t0 + back; val tEnd = tTop + 1.6 * down
        val dt = 1 / hz
        var qPrev: DoubleArray? = null
        var t = 0.0
        while (t < tEnd + 1.5) {
            val th: Double; val ph: Double
            when {
                t < t0 -> { th = 0.0; ph = 0.0 }
                t < tTop -> { val x = (t - t0) / back; th = a * (1 - cos(PI * x)) / 2; ph = -0.3 * phi * sin(PI * x) }
                t < tEnd -> { val x = (t - tTop) / down; th = a * cos(PI / 2 * x); ph = phi * x }
                else -> { th = a * cos(PI / 2 * 1.6); ph = phi * 1.6 }
            }
            // path: the swing plane turns about the vertical during the downswing, by pathDeg at impact
            val al = if (t < tTop) 0.0 else Math.toRadians(pathDeg) * ((t - tTop) / down).coerceAtMost(1.6)
            val z = doubleArrayOf(0.0, 0.0, 1.0)
            val swing = mul(axisAngle(z, al), mul(axisAngle(uTrue, th), axisAngle(z, -al)))
            // the face turns with the hands, about the club (not the whole pendulum about the vertical)
            val q = mul(swing, mul(axisAngle(z, ph), mount))
            qPrev?.let { qp ->
                val dq = mul(conj(qp), q).let { if (it[0] < 0) DoubleArray(4) { k -> -it[k] } else it }
                val vn = sqrt(dq[1] * dq[1] + dq[2] * dq[2] + dq[3] * dq[3])
                val k = if (vn < 1e-12) 0.0 else 2 * atan2(vn, dq[0]) / vn / dt
                val acc = rotate(conj(q), doubleArrayOf(0.0, 0.0, 9.81))
                // the ball: a 2-sample jolt along the shaft, shockAfter s after the pendulum is back at address
                val hit = shockAfter != null && t >= tTop + down + shockAfter && t < tTop + down + shockAfter + 2 * dt
                val j = if (hit) 15.0 else 0.0
                d.feedAccel(acc[0] + j + noise(0.05), acc[1] + noise(0.05), acc[2] + noise(0.05))
                d.feedGyro(t, dq[1] * k + gb[0] + noise(gyroNoise), dq[2] * k + gb[1] + noise(gyroNoise), dq[3] * k + gb[2] + noise(gyroNoise))
            }
            qPrev = q
            t += dt
        }
        return out
    }

    private fun check(hz: Double, back: Double, down: Double, amp: Double, face: Double, lefty: Boolean = false, seed: Int = 1) {
        val p = simulate(hz, back, down, amp, face, lefty, seed)
        assertNotNull("no putt detected", p); p!!
        assertEquals("face", face * if (lefty) -1 else 1, p.faceDeg, 0.4)
        assertEquals("tempo", back / down, p.tempo, 0.25)
        val speed = Math.toRadians(amp) * PI / (2 * down) * PuttDetector.LEVER
        assertEquals("speed", speed, p.speed, speed * 0.1)
        assertEquals("backswing", amp, p.backDeg, 1.0)
    }

    @Test fun closedFace100Hz() = check(100.0, 0.66, 0.33, 10.0, 2.0)
    @Test fun openFace100Hz() = check(100.0, 0.70, 0.35, 14.0, -1.5, seed = 2)
    @Test fun squareFace200Hz() = check(200.0, 0.60, 0.30, 8.0, 0.0, seed = 3)
    @Test fun slowTempo200Hz() = check(200.0, 0.90, 0.30, 12.0, 0.8, seed = 4)
    @Test fun shortPutt100Hz() = check(100.0, 0.45, 0.25, 4.0, -0.5, seed = 5)
    @Test fun leftHanded200Hz() = check(200.0, 0.65, 0.33, 10.0, 1.0, lefty = true, seed = 6)

    /** Face still turning at the pendulum bottom (sim: phi per downswing): the shock gives the face at contact. */
    @Test fun faceAtShockNotAtCrossing() {
        for ((delay, seed) in listOf(0.03 to 7, -0.02 to 8, 0.06 to 9)) {
            val down = 0.33; val face = 3.0
            val p = simulate(100.0, 0.66, down, 10.0, face, seed = seed, shockAfter = delay)!!
            assertTrue("shock found ($delay)", p.shock)
            assertEquals("face at contact ($delay)", face * (1 + delay / down), p.faceDeg, 0.4)
            assertEquals("down time ($delay)", (down + delay) * 1000, p.downMs.toDouble(), 15.0)
        }
        val p = simulate(100.0, 0.66, 0.33, 10.0, 3.0, seed = 10, shockAfter = 0.2)!! // too late: not the ball
        assertTrue(!p.shock); assertEquals(3.0, p.faceDeg, 0.4)
    }

    /** Calibrate with straight putts, then a putt whose head moves 2° left (out-to-in) at impact. */
    @Test fun pathAfterCalibration() {
        val raws = (1..5).map { simulate(100.0, 0.66, 0.33, 10.0, 0.5 * (it - 3), seed = 20 + it)!!.pathRaw }
        val (offset, spread) = pathCalibration(raws)
        assertTrue("spread $spread", spread < 1.0) // gyro noise at 100 Hz: about ±0.5° per putt
        for ((path, seed) in listOf(2.0 to 30, -3.0 to 31, 0.0 to 32)) {
            val p = simulate(100.0, 0.66, 0.33, 10.0, 1.0, seed = seed, pathDeg = path, pathOffset = offset)!!
            assertEquals("path $path", path, p.pathDeg, 1.0)
            assertEquals("face with path $path", 1.0, p.faceDeg, 0.5)
        }
        val lefty = simulate(100.0, 0.66, 0.33, 10.0, 1.0, lefty = true, seed = 33, pathDeg = 2.0, pathOffset = offset)!!
        assertEquals(-2.0, lefty.pathDeg, 1.0)
        assertTrue(simulate(100.0, 0.66, 0.33, 10.0, 1.0, seed = 34)!!.pathDeg.isNaN())
    }

    /** The head seen from above: back by LEVER·sin(amplitude), through the address point at impact. */
    @Test fun traceOfAStraightPutt() {
        simulate(100.0, 0.66, 0.33, 10.0, 0.0, seed = 50)!!
        val tr = lastDetector!!.trace()!!
        val back = PuttDetector.LEVER * Math.sin(Math.toRadians(10.0))
        assertEquals("backswing", -back, tr.along.min(), back * 0.1)
        assertEquals("at impact", 0.0, tr.along[tr.impact], 0.01)
        assertTrue("follow-through", tr.along.last() > 0.05)
        assertTrue("straight", tr.side.all { abs(it) < 0.01 })
        assertTrue(tr.top in 1 until tr.impact)
        val again = Trace.parse(tr.encode())!!
        assertEquals(tr.impact, again.impact); assertEquals(tr.along.last(), again.along.last(), 0.001)
        assertTrue(!again.leftHanded)
        assertTrue(Trace.parse(Trace(tr.along, tr.side, tr.top, tr.impact, leftHanded = true).encode())!!.leftHanded)
    }

    /**
     * Watch on the wrist: the forearm rolls much more than a face would (25°), and the arm is a bit
     * shakier. Tempo, backswing and speed still come out; the face and path are NaN, not a rejection.
     */
    @Test fun wristPutt() {
        for ((face, seed) in listOf(25.0 to 60, -18.0 to 61, 3.0 to 62)) {
            val p = simulate(100.0, 0.70, 0.35, 11.0, face, seed = seed, wrist = true, gyroNoise = 0.02)
            assertNotNull("wrist putt with roll $face", p); p!!
            assertTrue(p.faceDeg.isNaN()); assertTrue(p.pathDeg.isNaN())
            assertEquals("tempo", 2.0, p.tempo, 0.25)
            assertEquals("backswing", 11.0, p.backDeg, 1.0)
        }
        // on the grip, a 25° face is not a putt
        assertNull(simulate(100.0, 0.70, 0.35, 11.0, 25.0, seed = 60))
        // NaN face is stored and read back
        assertTrue(parsePutts(encodePutts(listOf(Putt(Double.NaN, 2.0, 1.0, 11.0, 700, 350, 9L))))[0].faceDeg.isNaN())
    }

    @Test fun stillWatchGivesNothing() {
        var out: Putt? = null
        val d = PuttDetector(onPutt = { out = it })
        var t = 0.0
        while (t < 5) { d.feedAccel(0.0, 0.0, 9.81); d.feedGyro(t, 0.001, -0.002, 0.0); t += 0.005 }
        assertNull(out)
        assertEquals(PuttDetector.State.ARMED, d.state)
    }

    @Test fun encodeRoundTrip() {
        val list = listOf(Putt(1.25, 2.1, 0.9, 10.5, 650, 310, 123L), Putt(-0.5, 1.9, 1.2, 14.0, 700, 360, 456L, pathDeg = -1.75))
        val back = parsePutts(encodePutts(list))
        assertEquals(2, back.size)
        assertEquals(-0.5, back[1].faceDeg, 1e-9); assertEquals(456L, back[1].ts); assertEquals(650, back[0].backMs)
        assertEquals(true, abs(back[0].speed - 0.9) < 1e-9)
        assertTrue(back[0].pathDeg.isNaN()); assertEquals(-1.75, back[1].pathDeg, 1e-9)
        // putts saved by 0.13 (7 fields) still load
        assertEquals(1, parsePutts("1.00,2.00,0.900,10.0,650,310,123").size)
    }
}
