package golf.tempo

/** The clubs offered for a shot, in bag order. */
val CLUBS = listOf("Driver", "Madera 3", "Madera 5", "Híbrido", "Hierro 4", "Hierro 5", "Hierro 6", "Hierro 7",
    "Hierro 8", "Hierro 9", "PW", "GW", "SW", "LW")

/**
 * One shot of the round: hit from [from], measured to [to] (where the next shot was played, or where
 * the player stood still on the green). [to] null = not measured yet.
 */
data class Shot(
    val hole: Int, val n: Int, val from: LatLon, val ts: Long,
    val club: String = "", val to: LatLon? = null, val auto: Boolean = true,
) {
    val metres: Int? get() = to?.let { dist(from, it).toInt() }
}

fun encodeShots(l: List<Shot>) = l.joinToString(";") { s ->
    listOf(s.hole, s.n, "%.7f".format(java.util.Locale.US, s.from.lat), "%.7f".format(java.util.Locale.US, s.from.lon),
        s.to?.let { "%.7f".format(java.util.Locale.US, it.lat) } ?: "", s.to?.let { "%.7f".format(java.util.Locale.US, it.lon) } ?: "",
        s.club.replace(",", " ").replace(";", " "), s.ts, if (s.auto) 1 else 0).joinToString(",")
}

fun parseShots(s: String): MutableList<Shot> = s.split(";").filter { it.isNotBlank() }.mapNotNull { r ->
    val f = r.split(",")
    try {
        val to = if (f[4].isEmpty()) null else LatLon(f[4].toDouble(), f[5].toDouble())
        Shot(f[0].toInt(), f[1].toInt(), LatLon(f[2].toDouble(), f[3].toDouble()), f[7].toLong(), f[6], to, f[8] == "1")
    } catch (_: Exception) { null }
}.toMutableList()

/** Average carry+roll per club over measured shots: club -> (average m, count). */
fun clubAverages(l: List<Shot>): List<Triple<String, Int, Int>> =
    l.filter { it.club.isNotEmpty() && it.metres != null }.groupBy { it.club }
        .map { (c, v) -> Triple(c, v.map { it.metres!! }.average().toInt(), v.size) }
        .sortedBy { CLUBS.indexOf(it.first).let { i -> if (i < 0) 99 else i } }

/**
 * Keeps the round's shots. Each swing (detected by the watch, or marked by hand) starts a shot at
 * the player's position and closes the previous one there. GPS jitters a few metres, so the
 * position is the average of the fixes of the last seconds (the player stands still at address).
 * Pure Kotlin so it can be tested without a device. Times are epoch ms.
 */
class ShotTracker(val shots: MutableList<Shot> = ArrayList()) {
    private class Fix(val t: Long, val p: LatLon, val acc: Float)
    private val fixes = ArrayDeque<Fix>()
    private var anchor: LatLon? = null
    private var anchorT = 0L

    /** The shot being played: the last one, while it is not measured. */
    val open: Shot? get() = shots.lastOrNull()?.takeIf { it.to == null }

    /**
     * A new GPS fix. [onGreen]: the player is on the green of the hole being played. Standing
     * still on the green for [STILL_MS] closes the open shot there (the ball is where they mark it).
     */
    fun fix(t: Long, p: LatLon, acc: Float, onGreen: Boolean) {
        fixes.addLast(Fix(t, p, acc))
        while (fixes.size > 1 && t - fixes.first().t > KEEP_MS) fixes.removeFirst()
        val o = open
        if (!onGreen || o == null) { anchor = null; return }
        val a = anchor
        if (a == null || dist(a, p) > STILL_M) { anchor = p; anchorT = t; return }
        if (t - anchorT >= STILL_MS && dist(o.from, a) > MIN_SHOT_M) close(o, position(t, a))
    }

    /** Best position at time [t]: fixes of the last seconds near the latest one, weighted by accuracy. */
    fun position(t: Long, near: LatLon? = null): LatLon? {
        val last = fixes.lastOrNull() ?: return null
        val ref = near ?: last.p
        val use = fixes.filter { t - it.t in -1000..AVG_MS && dist(it.p, ref) < 8 }.ifEmpty { listOf(last) }
        var w = 0.0; var lat = 0.0; var lon = 0.0
        for (f in use) { val k = 1.0 / (f.acc.coerceAtLeast(2f) * f.acc.coerceAtLeast(2f)); w += k; lat += f.p.lat * k; lon += f.p.lon * k }
        return LatLon(lat / w, lon / w)
    }

    /**
     * A swing at time [t] on [hole]. A swing within [SAME_SPOT_M] of the open shot's start (a
     * practice swing, then the real one) only moves that shot's start and time.
     * Returns the shot that was closed, if any.
     */
    fun swing(t: Long, hole: Int, par: Int? = null, auto: Boolean = true): Shot? {
        val p = position(t) ?: return null
        val o = open
        if (o != null && o.hole == hole && dist(o.from, p) < SAME_SPOT_M) {
            shots[shots.size - 1] = o.copy(from = p, ts = t, auto = auto && o.auto); return null
        }
        var closed: Shot? = null
        if (o != null && o.hole == hole) closed = close(o, p)
        val n = shots.count { it.hole == hole && it.ts / DAY == t / DAY } + 1
        val club = if (n == 1 && (par ?: 4) >= 4) "Driver" else ""
        shots.add(Shot(hole, n, p, t, club, null, auto))
        anchor = null
        return closed
    }

    private fun close(o: Shot, p: LatLon?): Shot? {
        p ?: return null
        val i = shots.indexOf(o); if (i < 0) return null
        shots[i] = o.copy(to = p)
        anchor = null
        return shots[i]
    }

    /** Live distance from the open shot's start to the player. */
    fun live(): Int? { val o = open ?: return null; val p = fixes.lastOrNull()?.p ?: return null; return dist(o.from, p).toInt() }

    fun lastClosed(): Shot? = shots.lastOrNull { it.to != null }

    companion object {
        const val KEEP_MS = 30_000L
        const val AVG_MS = 6_000L
        const val SAME_SPOT_M = 12.0
        const val STILL_M = 10.0
        const val STILL_MS = 10_000L
        const val MIN_SHOT_M = 15.0
        const val DAY = 86_400_000L
    }
}
