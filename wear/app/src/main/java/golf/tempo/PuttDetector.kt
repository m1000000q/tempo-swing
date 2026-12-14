package golf.tempo

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A putt as measured with the watch strapped to the grip.
 * faceDeg: face rotation at impact relative to address, + closed / − open (already flipped for lefties).
 * Impact = the shock of the ball on the accelerometer, or the pendulum back at its address angle if none.
 * path: see [pathDeg]; the target line comes from a calibration (straight putts along a line).
 * speed: estimated head speed in m/s (pendulum angular speed × [PuttDetector.LEVER]).
 */
data class Putt(
    val faceDeg: Double, val tempo: Double, val speed: Double, val backDeg: Double,
    val backMs: Int, val downMs: Int, val ts: Long = 0,
    /** Impact taken from the accelerometer shock of the ball (false: pendulum back at address). */
    val shock: Boolean = false,
    /**
     * Path: direction the head moves at impact against the target line, same sign as the face
     * (+ to the left = out-to-in for a right-hander, − in-to-out). NaN until the path is calibrated.
     */
    val pathDeg: Double = Double.NaN,
    /** Uncalibrated direction (deg, watch frame), for the calibration. Not stored. */
    val pathRaw: Double = Double.NaN,
)

/** Same text format on watch and phone: face,tempo,speed,back,backMs,downMs,ts,shock(0/1),path(NaN = none);... */
fun encodePutts(list: List<Putt>) = list.joinToString(";") {
    String.format(Locale.US, "%.2f,%.2f,%.3f,%.1f,%d,%d,%d,%d,%.2f", it.faceDeg, it.tempo, it.speed, it.backDeg, it.backMs, it.downMs, it.ts,
        if (it.shock) 1 else 0, it.pathDeg)
}

fun parsePutts(s: String): MutableList<Putt> = s.split(";").filter { it.isNotBlank() }.mapNotNull {
    val f = it.split(",")
    try { Putt(f[0].toDouble(), f[1].toDouble(), f[2].toDouble(), f[3].toDouble(), f[4].toInt(), f[5].toInt(), f[6].toLong(), f.getOrNull(7) == "1",
        f.getOrNull(8)?.toDoubleOrNull() ?: Double.NaN) } catch (_: Exception) { null }
}.toMutableList()

/**
 * The head seen from above, from the start of the stroke to a little after impact (m): [along] the
 * target line (+ towards the target) and [side] (+ to the left for a right-hander, as the path).
 * [top] and [impact] are indexes in the lists.
 */
class Trace(val along: List<Double>, val side: List<Double>, val top: Int, val impact: Int, val leftHanded: Boolean = false) {
    /** "top|impact|along,side;…[|L]" in mm; L for a left-hander. */
    fun encode() = "$top|$impact|" + along.indices.joinToString(";") { String.format(Locale.US, "%.0f,%.1f", along[it] * 1000, side[it] * 1000) } +
        if (leftHanded) "|L" else ""

    companion object {
        fun parse(s: String?): Trace? = try {
            val f = s!!.split("|"); val (t, i, pts) = f
            val xy = pts.split(";").map { it.split(",").let { (a, b) -> a.toDouble() / 1000 to b.toDouble() / 1000 } }
            Trace(xy.map { it.first }, xy.map { it.second }, t.toInt(), i.toInt(), f.getOrNull(3) == "L")
        } catch (_: Exception) { null }
    }
}

/**
 * Putting stroke from accelerometer + gyroscope (Android axes, m/s² and rad/s, time in seconds).
 *
 *  - Still at address: gravity gives "up" and the gyro bias is averaged out.
 *  - Moving: the gyro is integrated (quaternions) from that address orientation.
 *  - Pendulum angle = rotation about the horizontal axis of the backswing.
 *  - Face = rotation about the vertical at impact; impact = the shock of the ball on the accelerometer,
 *    or, without one, the pendulum back at its address angle.
 */
class PuttDetector(
    var leftHanded: Boolean = false,
    /** Raw path direction of a straight putt (deg), from the calibration; NaN: no path. */
    var pathOffset: Double = Double.NaN,
    private val onState: (State) -> Unit = {},
    private val onPutt: (Putt) -> Unit = {},
    /** A stroke-like movement that was not taken as a putt, with the reason (Spanish, short). */
    private val onReject: (String, Putt) -> Unit = { _, _ -> },
) {
    enum class State { WAIT_STILL, ARMED, BACKSWING, DOWNSWING }

    companion object {
        const val G = 9.81
        const val STILL_GYRO = 0.07   // rad/s
        const val STILL_ACC = 0.5     // m/s² away from g
        const val STILL_TIME = 0.4    // s
        const val QUIET = 0.10        // rad/s
        const val TRIGGER = 0.20      // rad/s: the stroke has started
        /** Shoulders (pivot) to putter head, m. */
        const val LEVER = 1.1
        const val RAW_SECONDS = 5.0
        /** Impact shock: jump of |a| between two samples (m/s²), searched this long around the crossing (s). */
        const val SHOCK_JUMP = 6.0
        const val SHOCK_BEFORE = 0.04
        const val SHOCK_AFTER = 0.08
        /** Path: head direction averaged over this long before impact (s). */
        const val PATH_WINDOW = 0.08
        /** The trace goes on this long after impact (s). */
        const val TRACE_AFTER = 0.3
    }

    var state = State.WAIT_STILL; private set
    /**
     * The watch is on the lead wrist, not on the grip: the forearm swings with the pendulum, so
     * tempo, backswing and speed hold, but its roll is not the face. Face and path come out NaN.
     */
    var wrist = false

    private var stillStart = -1.0
    private val accSum = DoubleArray(3); private val gyrSum = DoubleArray(3); private var stillN = 0
    private val bias = DoubleArray(3)

    private var q0 = doubleArrayOf(1.0, 0.0, 0.0, 0.0)
    private var q = q0.clone()
    private var lastT = -1.0
    private var lastStillT = 0.0
    private var lastAcc = doubleArrayOf(0.0, 0.0, G)

    private val u = DoubleArray(3)
    private var tStart = 0.0; private var tTop = 0.0; private var thetaMax = 0.0
    private var thetaPrev = 0.0; private var facePrev = 0.0; private var sPrev = 0.0
    /** Downswing samples (t, face, |a|, head velocity x, y), to find the shock of the ball around the crossing. */
    private val near = ArrayDeque<DoubleArray>()
    /** Last putt, to draw its trace: address orientation, gyro bias, start, top, impact, target direction (deg). */
    private var lastQ0: DoubleArray? = null; private val lastBias = DoubleArray(3)
    private var lastStart = 0.0; private var lastTop = 0.0; private var lastImpact = 0.0; private var lastDir = 0.0; private var lastLefty = false
    /** The putt as measured when the pendulum crossed its address angle, waiting for the shock. */
    private var cross: Putt? = null; private var tCross = 0.0

    /** (t, q) since stillness was lost, to find the real start of the stroke. */
    private val hist = ArrayList<DoubleArray>()
    /** Last still samples (t, bias-corrected gyro), for a very soft takeaway. */
    private val pre = ArrayDeque<DoubleArray>()
    /** Last [RAW_SECONDS] of raw data: t, ax, ay, az, gx, gy, gz. */
    val raw = ArrayDeque<DoubleArray>()

    fun reset() {
        state = State.WAIT_STILL; stillStart = -1.0; lastT = -1.0
        hist.clear(); pre.clear(); raw.clear(); near.clear(); cross = null
    }

    fun feedAccel(ax: Double, ay: Double, az: Double) { lastAcc = doubleArrayOf(ax, ay, az) }

    fun feedGyro(t: Double, gx: Double, gy: Double, gz: Double) {
        var dt = if (lastT < 0) 0.0 else t - lastT
        lastT = t
        if (dt <= 0 || dt > 0.05) dt = 0.0

        val a = lastAcc
        raw.addLast(doubleArrayOf(t, a[0], a[1], a[2], gx, gy, gz))
        while (raw.isNotEmpty() && t - raw.first()[0] > RAW_SECONDS) raw.removeFirst()

        val rawW = sqrt(gx * gx + gy * gy + gz * gz)
        val still = rawW < STILL_GYRO && abs(norm(a) - G) < STILL_ACC
        val w = doubleArrayOf(gx - bias[0], gy - bias[1], gz - bias[2])
        val wMag = norm(w)

        when (state) {
            State.WAIT_STILL, State.ARMED -> if (still) {
                if (stillStart < 0) { stillStart = t; stillN = 0; accSum.fill(0.0); gyrSum.fill(0.0) }
                for (i in 0..2) { accSum[i] += a[i] }
                gyrSum[0] += gx; gyrSum[1] += gy; gyrSum[2] += gz
                stillN++
                if (t - stillStart >= STILL_TIME) {
                    for (i in 0..2) bias[i] = gyrSum[i] / stillN
                    q0 = fromGravity(DoubleArray(3) { accSum[it] / stillN })
                    q = q0.clone()
                    if (state != State.ARMED) setState(State.ARMED)
                    if (t - stillStart > 1.0) stillStart = -1.0 // sliding window: follows small adjustments
                }
                lastStillT = t
                hist.clear()
                pre.addLast(doubleArrayOf(t, w[0], w[1], w[2]))
                while (pre.isNotEmpty() && t - pre.first()[0] > 0.6) pre.removeFirst()
            } else {
                stillStart = -1.0
                if (state == State.ARMED) {
                    if (hist.isEmpty()) hist.add(doubleArrayOf(lastStillT, q[0], q[1], q[2], q[3]))
                    q = integrate(q, w, dt); record(t)
                    if (wMag > TRIGGER) {
                        val ww = rotate(q, w)
                        val h = hypot(ww[0], ww[1])
                        if (h > TRIGGER * 0.6) {
                            u[0] = ww[0] / h; u[1] = ww[1] / h; u[2] = 0.0
                            thetaMax = 0.0; thetaPrev = swingAngle(); facePrev = faceAngle()
                            tStart = lastStillT
                            setState(State.BACKSWING)
                        }
                    }
                }
            }

            State.BACKSWING -> {
                q = integrate(q, w, dt); record(t)
                val th = swingAngle()
                if (th > thetaMax) { thetaMax = th; tTop = t }
                if (thetaMax > rad(1.0) && th < thetaMax - rad(0.4)) { tStart = findStart(); near.clear(); cross = null; setState(State.DOWNSWING) }
                else if (t - tStart > 3.0) abort()
                thetaPrev = th; facePrev = faceAngle(); sPrev = swingRate(w)
            }

            State.DOWNSWING -> {
                q = integrate(q, w, dt)
                val th = swingAngle(); val face = faceAngle(); val s = swingRate(w); val v = headVel(w)
                near.addLast(doubleArrayOf(t, face, norm(a), v[0], v[1]))
                while (near.size > 2 && t - near.first()[0] > 0.25) near.removeFirst()
                if (cross == null) {
                    if (th <= 0) {
                        val f = if (thetaPrev - th > 0) thetaPrev / (thetaPrev - th) else 1.0 // interpolate the zero crossing
                        tCross = (t - dt) + f * dt
                        val back = tTop - tStart; val down = tCross - tTop
                        cross = Putt(
                            faceDeg = Math.toDegrees(facePrev + f * (face - facePrev)),
                            tempo = back / down,
                            speed = abs(sPrev + f * (s - sPrev)) * LEVER,
                            backDeg = Math.toDegrees(thetaMax),
                            backMs = (back * 1000).toInt(), downMs = (down * 1000).toInt(),
                        )
                    } else if (t - tTop > 2.0) abort()
                    else { thetaPrev = th; facePrev = face; sPrev = s }
                }
                val c = cross
                if (c != null) {
                    val k = findShock()
                    if (k >= 0 || t - tCross > SHOCK_AFTER) finish(c, k)
                }
            }
        }
    }

    /**
     * Index in [near] of the first sample after the ball was hit: the accelerometer magnitude jumps
     * by more than [SHOCK_JUMP] from one sample to the next. On the Watch4 the putter is back at its
     * address angle up to ~50 ms before or after the real contact, and the face keeps turning
     * 2–4° per 50 ms there, so the shock is the better impact moment. −1 if not (yet) found.
     */
    private fun findShock(): Int {
        for (k in 1 until near.size) {
            val tk = near[k][0]
            if (tk < tCross - SHOCK_BEFORE || tk > tCross + SHOCK_AFTER) continue
            if (abs(near[k][2] - near[k - 1][2]) > SHOCK_JUMP) return k
        }
        return -1
    }

    /** Emit the putt: face (and downswing time) at the last sample before the shock, or at the crossing. */
    private fun finish(c: Putt, k: Int) {
        var p = c
        if (k >= 1) {
            val before = near[k - 1]
            val tImp = (before[0] + near[k][0]) / 2
            val back = tTop - tStart; val down = tImp - tTop
            p = c.copy(faceDeg = Math.toDegrees(before[1]), tempo = back / down, downMs = (down * 1000).toInt(), shock = true)
        }
        // path: mean head velocity over the last 80 ms before impact (one gyro sample alone is ±0.7° of noise)
        val tEnd = if (k >= 1) near[k - 1][0] else tCross
        var vx = 0.0; var vy = 0.0
        for (r in near) if (r[0] > tEnd - PATH_WINDOW && r[0] <= tEnd + 1e-6) { vx += r[3]; vy += r[4] }
        p = p.copy(pathRaw = if (vx == 0.0 && vy == 0.0) Double.NaN else Math.toDegrees(atan2(vy, vx)))
        if (!pathOffset.isNaN()) p = p.copy(pathDeg = Math.toDegrees(wrap(Math.toRadians(p.pathRaw - pathOffset))))
        lastQ0 = q0.clone(); bias.copyInto(lastBias); lastStart = tStart; lastTop = tTop; lastImpact = tEnd
        lastDir = if (!pathOffset.isNaN()) pathOffset else if (!p.pathRaw.isNaN()) p.pathRaw else 0.0; lastLefty = leftHanded
        if (leftHanded) p = p.copy(faceDeg = -p.faceDeg, pathDeg = -p.pathDeg)
        if (wrist) p = p.copy(faceDeg = Double.NaN, pathDeg = Double.NaN, pathRaw = Double.NaN)
        cross = null
        stillStart = -1.0
        setState(State.WAIT_STILL)
        val why = rejectReason(p)
        if (why == null) onPutt(p) else if (p.backDeg >= 1.5) onReject(why, p)
    }

    /**
     * The last putt seen from above, integrated again from the raw data (call it ~[TRACE_AFTER] s
     * after the putt, so the follow-through is there). The head hangs [LEVER] below the pivot.
     * Along the calibrated target line, or along the putt's own direction at impact without one.
     */
    fun trace(): Trace? {
        var qq = lastQ0?.clone() ?: return null
        val a = ArrayList<Double>(); val sd = ArrayList<Double>()
        var x = 0.0; var y = 0.0; var tPrev = -1.0; var top = -1; var impact = -1
        val c = cos(Math.toRadians(lastDir)); val sn = sin(Math.toRadians(lastDir)); val flip = if (lastLefty) -1 else 1
        for (r in raw) {
            val t = r[0]
            if (t < lastStart) continue
            if (t > lastImpact + TRACE_AFTER) break
            if (tPrev >= 0 && t - tPrev in 0.0..0.05) {
                val w = doubleArrayOf(r[4] - lastBias[0], r[5] - lastBias[1], r[6] - lastBias[2])
                qq = integrate(qq, w, t - tPrev)
                val ww = rotate(qq, w)
                x += -ww[1] * LEVER * (t - tPrev); y += ww[0] * LEVER * (t - tPrev)
            }
            tPrev = t
            if (top < 0 && t >= lastTop) top = a.size
            if (impact < 0 && t >= lastImpact) impact = a.size
            a.add(x * c + y * sn); sd.add((-x * sn + y * c) * flip)
        }
        if (a.size < 10 || top < 0 || impact < 0) return null
        return Trace(a, sd, top, impact, lastLefty)
    }

    /** Raw data of the last stroke as CSV (seconds, m/s², rad/s), for tuning on the phone. */
    fun rawCsv(): String = "t_s,ax,ay,az,gx,gy,gz\n" + raw.joinToString("\n") { r ->
        String.format(Locale.US, "%.4f,%.3f,%.3f,%.3f,%.4f,%.4f,%.4f", r[0], r[1], r[2], r[3], r[4], r[5], r[6])
    }

    /**
     * Why this is not a putt, or null if it is. From real sessions: grabbing the putter or a jolt gives
     * a 1.5–2.5° "backswing" in 0.15–0.3 s, settling the putter ~3°; real putts had 5.5–13° in 0.6–0.9 s.
     * Speed is not used: opening the face with the hands lowers the measured pendulum speed, and a
     * speed limit dropped 3 of 5 deliberately open putts (2026-12-10).
     */
    fun rejectReason(p: Putt): String? = when {
        p.backDeg < 3.5 -> "subida muy corta"
        p.backMs < 350 -> "subida muy rápida"
        p.downMs < 200 -> "bajada muy rápida"
        p.backMs > 2500 || p.downMs > 1500 -> "movimiento muy lento"
        p.backDeg >= 40 -> "no parece un putt"
        abs(p.faceDeg) >= 20 -> "cara fuera de rango"
        p.tempo < 0.7 || p.tempo > 5.0 -> "tempo fuera de rango"
        else -> null
    }

    /**
     * Horizontal direction the putter head moves (in the address frame, x/y; its angle is counter-clockwise from above): the
     * head hangs below the pivot, so it moves perpendicular to the horizontal part of the rotation.
     * Turning about the vertical (the face) does not change it.
     */
    private fun headVel(w: DoubleArray): DoubleArray { val ww = rotate(q, w); return doubleArrayOf(-ww[1], ww[0]) }

    private fun abort() { stillStart = -1.0; cross = null; setState(State.WAIT_STILL) }
    private fun setState(s: State) { state = s; onState(s) }
    private fun record(t: Double) { hist.add(doubleArrayOf(t, q[0], q[1], q[2], q[3])) }

    /** Last moment before the top with the pendulum still at ~0. */
    private fun findStart(): Double {
        if (hist.isNotEmpty()) {
            val t0 = hist[0][0]
            val tPre = refineStart(t0)
            if (tPre < t0) return tPre // it was already moving while it looked still
        }
        val thr = max(rad(0.05), 0.003 * thetaMax)
        val cq0 = conj(q0)
        var tPrev = -1.0; var thPrev = 0.0
        for (i in hist.indices.reversed()) {
            val h = hist[i]
            if (h[0] > tTop) continue
            val th = twist(mul(doubleArrayOf(h[1], h[2], h[3], h[4]), cq0), u)
            if (th < thr) {
                if (tPrev < 0) return h[0]
                return h[0] + (thr - th) / (thPrev - th) * (tPrev - h[0])
            }
            tPrev = h[0]; thPrev = th
        }
        return if (hist.isEmpty()) tTop else hist[0][0]
    }

    private fun refineStart(fallback: Double): Double {
        val p = pre.toList()
        var start = fallback
        for (i in p.indices.reversed()) {
            if (i < 2) break
            var sAvg = 0.0
            for (k in 0..2) { val ww = rotate(q0, doubleArrayOf(p[i - k][1], p[i - k][2], p[i - k][3])); sAvg += (ww[0] * u[0] + ww[1] * u[1]) / 3 }
            if (sAvg < 0.015) break
            start = p[i][0]
        }
        return start
    }

    // --- geometry ---
    private fun rel() = mul(q, conj(q0))
    private fun faceAngle() = twist(rel(), doubleArrayOf(0.0, 0.0, 1.0))
    private fun swingAngle() = twist(rel(), u)
    private fun swingRate(w: DoubleArray): Double { val ww = rotate(q, w); return ww[0] * u[0] + ww[1] * u[1] }
    private fun rad(deg: Double) = Math.toRadians(deg)
}

internal fun twist(r: DoubleArray, n: DoubleArray): Double {
    var ang = 2 * atan2(r[1] * n[0] + r[2] * n[1] + r[3] * n[2], r[0])
    if (ang > PI) ang -= 2 * PI
    if (ang < -PI) ang += 2 * PI
    return ang
}

/** Quaternion (sensor → world) that takes the measured gravity to +Z. */
internal fun fromGravity(a: DoubleArray): DoubleArray {
    val n = norm(a); val vx = a[0] / n; val vy = a[1] / n; val vz = a[2] / n
    if (vz < -0.9999) return doubleArrayOf(0.0, 1.0, 0.0, 0.0)
    return qnorm(doubleArrayOf(1 + vz, vy, -vx, 0.0))
}

internal fun integrate(q: DoubleArray, w: DoubleArray, dt: Double): DoubleArray {
    val m = norm(w)
    if (m < 1e-12 || dt == 0.0) return q
    val h = m * dt / 2; val s = sin(h) / m
    return qnorm(mul(q, doubleArrayOf(cos(h), w[0] * s, w[1] * s, w[2] * s)))
}

internal fun mul(a: DoubleArray, b: DoubleArray) = doubleArrayOf(
    a[0] * b[0] - a[1] * b[1] - a[2] * b[2] - a[3] * b[3],
    a[0] * b[1] + a[1] * b[0] + a[2] * b[3] - a[3] * b[2],
    a[0] * b[2] - a[1] * b[3] + a[2] * b[0] + a[3] * b[1],
    a[0] * b[3] + a[1] * b[2] - a[2] * b[1] + a[3] * b[0])

internal fun conj(a: DoubleArray) = doubleArrayOf(a[0], -a[1], -a[2], -a[3])

internal fun rotate(q: DoubleArray, v: DoubleArray): DoubleArray {
    val r = mul(mul(q, doubleArrayOf(0.0, v[0], v[1], v[2])), conj(q))
    return doubleArrayOf(r[1], r[2], r[3])
}

internal fun qnorm(a: DoubleArray): DoubleArray {
    val n = sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2] + a[3] * a[3])
    return doubleArrayOf(a[0] / n, a[1] / n, a[2] / n, a[3] / n)
}

internal fun norm(v: DoubleArray) = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])

/** Angle to (−π, π]. */
internal fun wrap(a: Double): Double { var x = a % (2 * PI); if (x > PI) x -= 2 * PI; if (x <= -PI) x += 2 * PI; return x }

/**
 * Path calibration from straight putts along a line: the target direction is the mean of their raw
 * path directions (deg). Returns (offset, spread in deg).
 */
fun pathCalibration(raws: List<Double>): Pair<Double, Double> {
    val x = raws.sumOf { cos(Math.toRadians(it)) }; val y = raws.sumOf { sin(Math.toRadians(it)) }
    val mean = Math.toDegrees(atan2(y, x))
    val dev = raws.map { Math.toDegrees(wrap(Math.toRadians(it - mean))) }
    val sd = if (dev.size > 1) sqrt(dev.sumOf { it * it } / (dev.size - 1)) else 0.0
    return mean to sd
}
