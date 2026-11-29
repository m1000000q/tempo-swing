package golf.tempo

import kotlin.math.max

data class Swing(val backMs: Int, val downMs: Int, val peakDps: Int) {
    val ratio: Double get() = backMs.toDouble() / downMs
}

enum class Phase { ADDRESS, READY, SWING, COOLDOWN }

/**
 * Detects a golf swing from gyroscope magnitude (deg/s) and measures its tempo.
 * address (still) -> takeaway -> top (slowest point before the downswing) -> impact (peak speed).
 * Pure Kotlin so it can be unit-tested without a device.
 */
class SwingDetector(
    private val onPhase: (Phase) -> Unit = {},
    private val onSwing: (Swing) -> Unit = {},
    private val onReject: (String) -> Unit = {},
) {
    companion object {
        const val STILL = 15.0      // deg/s: below this the arm counts as still
        const val START = 40.0      // deg/s: above this the takeaway has started
        const val BACKTRACK = 12.0  // deg/s: walk back to here to find the real start
        const val MIN_PEAK = 400.0  // deg/s: a real swing reaches at least this
        const val STILL_MS = 600.0
        const val SMOOTH_MS = 20.0
    }

    var phase = Phase.ADDRESS
        private set
    private val buf = ArrayDeque<DoubleArray>()
    private var rec = ArrayList<DoubleArray>()
    private var stillT = -1.0
    private var lowT = -1.0
    private var peak = 0.0
    private var peakT = 0.0
    private var coolUntil = 0.0

    fun reset() { phase = Phase.ADDRESS; stillT = -1.0; buf.clear(); onPhase(phase) }

    private fun set(p: Phase) { if (p != phase) { phase = p; onPhase(p) } }

    fun feed(t: Double, g: Double) {
        buf.addLast(doubleArrayOf(t, g))
        while (buf.isNotEmpty() && t - buf.first()[0] > 1000) buf.removeFirst()
        when (phase) {
            Phase.COOLDOWN -> if (t > coolUntil) { stillT = -1.0; set(Phase.ADDRESS) }
            Phase.ADDRESS -> {
                if (g < STILL) {
                    if (stillT < 0) stillT = t
                    if (t - stillT >= STILL_MS) set(Phase.READY)
                } else stillT = -1.0
            }
            Phase.READY -> if (g > START) {
                var i = buf.size - 1
                while (i > 0 && buf[i][1] >= BACKTRACK && t - buf[i][0] < 400) i--
                rec = ArrayList(buf.toList().subList(i, buf.size))
                peak = 0.0; lowT = -1.0
                set(Phase.SWING)
            }
            Phase.SWING -> {
                rec.add(doubleArrayOf(t, g))
                if (g > peak) { peak = g; peakT = t }
                val dur = t - rec[0][0]
                if (peak < MIN_PEAK) { // waggle or fidget, not a swing
                    if (g < STILL) { if (lowT < 0) lowT = t; if (t - lowT > 800) set(Phase.READY) } else lowT = -1.0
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

    private fun analyze(r: List<DoubleArray>) {
        val n = r.size
        val t = DoubleArray(n) { r[it][0] }
        val s = DoubleArray(n)
        var lo = 0; var hi = 0; var sum = 0.0
        for (i in 0 until n) { // centred moving average over ±SMOOTH_MS
            while (hi < n && t[hi] <= t[i] + SMOOTH_MS) { sum += r[hi][1]; hi++ }
            while (t[lo] < t[i] - SMOOTH_MS) { sum -= r[lo][1]; lo++ }
            s[i] = sum / (hi - lo)
        }
        var mx = 0.0
        for (v in s) mx = max(mx, v)
        val imp = s.indexOfFirst { it >= 0.97 * mx }
        val t0 = t[0]; val tI = t[imp]
        var top = -1; var mn = Double.MAX_VALUE
        for (i in 0 until imp) {
            if (t[i] < t0 + 0.3 * (tI - t0) || t[i] > tI - 80) continue
            if (s[i] < mn) { mn = s[i]; top = i }
        }
        if (top < 0) { onReject("No reconocí el swing"); return }
        val back = t[top] - t0
        val down = tI - t[top]
        if (back < 350 || back > 2000 || down < 120 || down > 700) { onReject("No parece un swing completo"); return }
        onSwing(Swing(back.toInt(), down.toInt(), r.maxOf { it[1] }.toInt()))
    }
}

/** Short verdict for a small screen. Target backswing in ms (24/8 tempo = 800). */
fun verdict(sw: Swing, targetBackMs: Int = 800): String {
    val q = sw.ratio
    return when {
        q in 2.7..3.3 -> "Ratio de tour"
        q < 2.7 && sw.backMs < targetBackMs * 0.85 -> "Subida apurada"
        q < 2.7 -> "Bajada sin aceleración"
        sw.backMs > targetBackMs * 1.2 -> "Subida lenta o pausa arriba"
        else -> "Bajada muy brusca"
    }
}
