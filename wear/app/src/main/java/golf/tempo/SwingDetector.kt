package golf.tempo

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * One measured swing.
 * @param topClear the top was found where the forearm's rotation reverses (true) or only as the
 *   slowest moment of the transition (false, less precise).
 * @param impactByAccel impact was found as the strike in the accelerometer (true) or as the peak
 *   rotation speed (false, e.g. a practice swing without ball).
 */
data class Swing(
    val backMs: Int, val downMs: Int, val peakDps: Int,
    val topClear: Boolean = true, val impactByAccel: Boolean = false,
    /** When it was hit (epoch ms); links the swing to its raw sensor data. 0 = unknown. */
    val ts: Long = 0,
) {
    val ratio: Double get() = backMs.toDouble() / downMs
}

/** A movement that started like a swing but was discarded, with what was measured anyway. */
data class Rejected(val reason: String, val backMs: Int?, val downMs: Int?, val peakDps: Int)

enum class Phase { ADDRESS, READY, SWING, COOLDOWN }

/** Thresholds the player can tune in calibration. */
data class DetectorConfig(val stillDps: Double = 15.0, val minPeakDps: Double = 650.0)

/**
 * Detects a golf swing from the watch's gyroscope (deg/s, 3 axes) and accelerometer (m/s², 3 axes).
 *
 * address (still) -> takeaway -> top -> impact:
 *  - takeaway: first movement after stillness, walked back to where it really began;
 *  - impact: peak rotation speed, refined to the strike in the accelerometer when there is one;
 *  - top: the forearm rotates mostly about one axis on the way up; projecting the gyroscope on that
 *    axis gives a signal that is positive going up and negative coming down, and the top is where
 *    it crosses zero. If there is no clean crossing it falls back to the slowest moment.
 * Pure Kotlin so it can be unit-tested without a device.
 */
class SwingDetector(
    var config: DetectorConfig = DetectorConfig(),
    private val onPhase: (Phase) -> Unit = {},
    private val onSwing: (Swing) -> Unit = {},
    private val onReject: (Rejected) -> Unit = {},
) {
    private class S(val t: Double, val x: Double, val y: Double, val z: Double) {
        val m = sqrt(x * x + y * y + z * z)
    }

    var phase = Phase.ADDRESS
        private set
    /** Raw samples of the last analysed movement: t, gx, gy, gz (gyro) — for calibration export. */
    var lastRaw: List<DoubleArray> = emptyList()
        private set
    private val buf = ArrayDeque<S>()
    private val acc = ArrayDeque<DoubleArray>() // t, |a|
    private var rec = ArrayList<S>()
    private var stillT = -1.0
    private var lowT = -1.0
    private var peak = 0.0
    private var peakT = 0.0
    private var coolUntil = 0.0

    fun reset() { phase = Phase.ADDRESS; stillT = -1.0; buf.clear(); acc.clear(); onPhase(phase) }

    private fun set(p: Phase) { if (p != phase) { phase = p; onPhase(p) } }

    fun feedAccel(t: Double, x: Double, y: Double, z: Double) {
        acc.addLast(doubleArrayOf(t, sqrt(x * x + y * y + z * z)))
        while (acc.isNotEmpty() && t - acc.first()[0] > 6000) acc.removeFirst()
    }

    /** Gyroscope sample in deg/s. Also accepts a magnitude only (x = magnitude, y = z = 0). */
    fun feed(t: Double, x: Double, y: Double = 0.0, z: Double = 0.0) {
        val s = S(t, x, y, z); val g = s.m
        buf.addLast(s)
        while (buf.isNotEmpty() && t - buf.first().t > 1000) buf.removeFirst()
        when (phase) {
            Phase.COOLDOWN -> if (t > coolUntil) { stillT = -1.0; set(Phase.ADDRESS) }
            Phase.ADDRESS -> {
                if (g < config.stillDps) {
                    if (stillT < 0) stillT = t
                    if (t - stillT >= 600) set(Phase.READY)
                } else stillT = -1.0
            }
            Phase.READY -> if (g > max(40.0, config.stillDps * 2.5)) {
                var i = buf.size - 1
                while (i > 0 && buf[i].m >= config.stillDps * 0.8 && t - buf[i].t < 400) i--
                rec = ArrayList(buf.toList().subList(i, buf.size))
                peak = 0.0; lowT = -1.0
                set(Phase.SWING)
            }
            Phase.SWING -> {
                rec.add(s)
                if (g > peak) { peak = g; peakT = t }
                val dur = t - rec[0].t
                if (peak < config.minPeakDps) { // waggle, fidget or a short practice move
                    if (g < config.stillDps) { if (lowT < 0) lowT = t; if (t - lowT > 800) set(Phase.READY) } else lowT = -1.0
                    if (dur > 3000) { stillT = -1.0; set(Phase.ADDRESS) }
                    return
                }
                if (g < 80) { if (lowT < 0) lowT = t } else lowT = -1.0
                if ((lowT >= 0 && t - lowT > 300) || t - peakT > 1500 || dur > 5000) {
                    analyze(rec)
                    coolUntil = t + 1200
                    set(Phase.COOLDOWN)
                }
            }
        }
    }

    private fun smooth(r: List<S>, f: (S) -> Double, ms: Double = 20.0): DoubleArray {
        val n = r.size; val out = DoubleArray(n)
        var lo = 0; var hi = 0; var sum = 0.0
        for (i in 0 until n) {
            while (hi < n && r[hi].t <= r[i].t + ms) { sum += f(r[hi]); hi++ }
            while (r[lo].t < r[i].t - ms) { sum -= f(r[lo]); lo++ }
            out[i] = sum / (hi - lo)
        }
        return out
    }

    private fun analyze(r: List<S>) {
        lastRaw = r.map { doubleArrayOf(it.t, it.x, it.y, it.z) }
        val n = r.size
        val t = DoubleArray(n) { r[it].t }
        val mag = smooth(r, { it.m })
        val peakDps = r.maxOf { it.m }.toInt()

        // Impact: peak rotation speed on a lightly smoothed signal (if the gyro saturates, the first
        // sample of the flat top) ...
        val fine = smooth(r, { it.m }, 7.0)
        var imp = 0
        for (i in fine.indices) if (fine[i] > fine[imp]) imp = i
        var tI = t[imp]
        // ... refined to the strike: the sharpest jump of |a| from 80 ms before to 40 ms after.
        var byAccel = false
        val a = acc.filter { it[0] >= tI - 80 && it[0] <= tI + 40 }
        if (a.size >= 4) {
            val jerks = a.zipWithNext().map { (p, q) -> abs(q[1] - p[1]) / max(1.0, q[0] - p[0]) to q[0] }
            val best = jerks.maxBy { it.first }
            val typical = jerks.map { it.first }.sorted()[jerks.size / 2]
            if (best.first > 3 * typical && best.first > 0.5) { tI = best.second; byAccel = true }
        }

        // Rough top: slowest moment 120-700 ms before impact (a downswing never takes longer).
        var rough = -1; var mn = Double.MAX_VALUE
        for (i in 0 until imp) {
            if (t[i] < tI - 700 || t[i] > tI - 120) continue
            if (mag[i] < mn) { mn = mag[i]; rough = i }
        }
        if (rough < 0) { onReject(Rejected("No encontré el top", null, null, peakDps)); return }

        // Takeaway: the backswing is one hump of rotation before the top. Walk back from its peak to
        // where it began, so a forward press or waggle before the swing does not count as backswing.
        var bp = rough
        for (i in 0 until rough) if (t[i] >= t[rough] - 1500 && mag[i] > mag[bp]) bp = i
        var st = bp
        while (st > 0 && mag[st] > 0.08 * mag[bp]) st--
        while (st > 0 && mag[st - 1] <= mag[st] + 1) st--
        val tStart = t[st]

        // Precise top: zero crossing of the rotation projected on the backswing's main axis.
        var ax = 0.0; var ay = 0.0; var az = 0.0
        for (i in st..rough) { ax += r[i].x; ay += r[i].y; az += r[i].z }
        val al = sqrt(ax * ax + ay * ay + az * az)
        var tTop = t[rough]; var clear = false
        if (al > 1e-6) {
            val w = smooth(r, { (it.x * ax + it.y * ay + it.z * az) / al })
            var wp = st
            for (i in st..rough) if (w[i] > w[wp]) wp = i
            for (i in wp + 1 until imp) {
                if (w[i - 1] > 0 && w[i] <= 0) {
                    val tc = t[i - 1] + (t[i] - t[i - 1]) * w[i - 1] / (w[i - 1] - w[i])
                    if (abs(tc - t[rough]) <= 150 && tc < tI - 60) { tTop = tc; clear = true }
                    break
                }
            }
        }

        val back = tTop - tStart
        val down = tI - tTop
        when {
            back < 350 -> onReject(Rejected("Subida muy corta", back.toInt(), down.toInt(), peakDps))
            back > 2000 -> onReject(Rejected("Subida muy larga", back.toInt(), down.toInt(), peakDps))
            down < 120 -> onReject(Rejected("Bajada muy corta", back.toInt(), down.toInt(), peakDps))
            down > 600 -> onReject(Rejected("Bajada muy larga", back.toInt(), down.toInt(), peakDps))
            else -> onSwing(Swing(back.toInt(), down.toInt(), peakDps, clear, byAccel))
        }
    }
}

/** Where a ratio falls against the player's range. */
enum class Band { GOOD, NEAR, FAST_DOWN, SLOW_DOWN }

fun band(ratio: Double, min: Double, max: Double, margin: Double = 0.2): Band = when {
    ratio > max -> Band.FAST_DOWN   // downswing short compared to the backswing
    ratio < min -> Band.SLOW_DOWN   // downswing long compared to the backswing (or rushed backswing)
    ratio < min + margin || ratio > max - margin -> Band.NEAR
    else -> Band.GOOD
}

/** Short verdict for a small screen. */
fun verdict(sw: Swing, min: Double = 2.5, max: Double = 3.5): String = when (band(sw.ratio, min, max)) {
    Band.GOOD -> "Buen ritmo"
    Band.NEAR -> "Cerca del límite"
    Band.FAST_DOWN -> "Bajada rápida para tu subida"
    Band.SLOW_DOWN -> "Bajada lenta para tu subida"
}

/**
 * Which half of the swing moved the ratio: each time is compared with the player's usual one (median of
 * earlier swings, at least 5) or, before there are enough, with a typical amateur swing (850 / 300 ms).
 * Ratio high -> longer backswing or quicker downswing; ratio low -> shorter backswing or slower downswing;
 * the one that changed more (relative to its usual time) is the cause.
 */
data class Cause(val text: String, val deltaMs: Int, val usual: Boolean)

fun cause(sw: Swing, earlier: List<Swing>, min: Double = 2.5, max: Double = 3.5): Cause? {
    val b = band(sw.ratio, min, max)
    if (b == Band.GOOD || b == Band.NEAR) return null
    val recent = earlier.takeLast(20)
    val usual = recent.size >= 5
    fun median(v: List<Int>) = v.sorted()[v.size / 2].toDouble()
    val back0 = if (usual) median(recent.map { it.backMs }) else 850.0
    val down0 = if (usual) median(recent.map { it.downMs }) else 300.0
    val db = sw.backMs / back0 - 1; val dd = sw.downMs / down0 - 1
    val dBack = (sw.backMs - back0).toInt(); val dDown = (sw.downMs - down0).toInt()
    return if (b == Band.FAST_DOWN) {
        if (db >= -dd) Cause("Subida lenta", dBack, usual) else Cause("Bajada rápida", dDown, usual)
    } else {
        if (-db >= dd) Cause("Subida apurada", dBack, usual) else Cause("Bajada lenta", dDown, usual)
    }
}

/** "Subida lenta +180 ms" */
fun Cause.short() = "$text ${if (deltaMs >= 0) "+" else "−"}${kotlin.math.abs(deltaMs)} ms"
