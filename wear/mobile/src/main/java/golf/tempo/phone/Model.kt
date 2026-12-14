package golf.tempo.phone

/** A swing as the watch sends it: back,down,peak,topClear,impactByAccel,ts */
data class Swing(val backMs: Int, val downMs: Int, val peakDps: Int, val topClear: Boolean, val impactByAccel: Boolean, val ts: Long) {
    val ratio get() = backMs.toDouble() / downMs
}

/** Raw gyro of one movement: times (sensor ms) and the three axes in deg/s. */
class Raw(val ts: Long, val rejected: String?, val t: DoubleArray, val x: DoubleArray, val y: DoubleArray, val z: DoubleArray, val csv: String) {
    val mag = DoubleArray(t.size) { Math.sqrt(x[it] * x[it] + y[it] * y[it] + z[it] * z[it]) }
}

fun parseSwings(s: String): List<Swing> = s.split(";").filter { it.isNotBlank() }.mapNotNull {
    val f = it.split(",")
    try { Swing(f[0].toInt(), f[1].toInt(), f[2].toInt(), f.getOrNull(3) != "0", f.getOrNull(4) == "1", f.getOrNull(5)?.toLongOrNull() ?: 0) } catch (_: Exception) { null }
}

fun parseRaw(ts: Long, rejected: String?, csv: String): Raw? = try {
    val rows = csv.lines().drop(1).filter { it.isNotBlank() }.map { l -> l.split(",").map(String::toDouble) }
    Raw(ts, rejected, DoubleArray(rows.size) { rows[it][0] }, DoubleArray(rows.size) { rows[it][1] },
        DoubleArray(rows.size) { rows[it][2] }, DoubleArray(rows.size) { rows[it][3] }, csv)
} catch (_: Exception) { null }

enum class Band { GOOD, NEAR, OUT }

fun band(r: Double, min: Double, max: Double) = when {
    r < min || r > max -> Band.OUT
    r < min + 0.2 || r > max - 0.2 -> Band.NEAR
    else -> Band.GOOD
}

/**
 * Which half moved the ratio out of range: each time against the player's usual one (median of the
 * up to 20 earlier swings, at least 5) or a typical swing (850 / 300 ms). Same rule as on the watch.
 */
fun cause(sw: Swing, earlier: List<Swing>, min: Double, max: Double): String? {
    if (sw.ratio in min..max) return null
    val recent = earlier.takeLast(20)
    val usual = recent.size >= 5
    fun median(v: List<Int>) = v.sorted()[v.size / 2].toDouble()
    val back0 = if (usual) median(recent.map { it.backMs }) else 850.0
    val down0 = if (usual) median(recent.map { it.downMs }) else 300.0
    val db = sw.backMs / back0 - 1; val dd = sw.downMs / down0 - 1
    fun d(ms: Double) = (if (ms >= 0) "+" else "−") + Math.abs(ms).toInt() + " ms"
    val ref = if (usual) "tu habitual" else "un swing típico"
    return if (sw.ratio > max) {
        if (db >= -dd) "Subida lenta: ${d(sw.backMs - back0)} vs $ref" else "Bajada rápida: ${d(sw.downMs - down0)} vs $ref"
    } else {
        if (-db >= dd) "Subida apurada: ${d(sw.backMs - back0)} vs $ref" else "Bajada lenta: ${d(sw.downMs - down0)} vs $ref"
    }
}

/**
 * A putt as the watch sends it: face,tempo,speed,back,backMs,downMs,ts[,shock,path]. Face + closed / − open.
 * Path + out-to-in / − in-to-out (right-hander), NaN when the watch's path is not calibrated.
 */
data class Putt(val faceDeg: Double, val tempo: Double, val speed: Double, val backDeg: Double, val backMs: Int, val downMs: Int, val ts: Long,
                val pathDeg: Double = Double.NaN, val fromM5: Boolean = false) {
    /** Measured with the watch on the wrist: tempo, backswing and speed only, no face (NaN). */
    val wrist get() = faceDeg.isNaN()
}

fun parsePutts(s: String): List<Putt> = s.split(";").filter { it.isNotBlank() }.mapNotNull {
    val f = it.split(",")
    try { Putt(f[0].toDouble(), f[1].toDouble(), f[2].toDouble(), f[3].toDouble(), f[4].toInt(), f[5].toInt(), f[6].toLong(),
        f.getOrNull(8)?.toDoubleOrNull() ?: Double.NaN) } catch (_: Exception) { null }
}

/**
 * One line from the M5 putt sensor: "PUTT face,tempo,speed,back,backMs,downMs,ts,shock,path#top|impact|mm,mm;…[|L]".
 * Same fields as the watch's putts; the trace after '#' may be missing.
 */
fun parseM5Putt(line: String): Pair<Putt, Trace?>? {
    if (!line.startsWith("PUTT ")) return null
    val body = line.substring(5).trim()
    val hash = body.indexOf('#')
    val p = parsePutts(if (hash < 0) body else body.substring(0, hash)).firstOrNull() ?: return null
    return p.copy(fromM5 = true) to (if (hash < 0) null else Trace.parse(body.substring(hash + 1)))
}

/** The M5's "INFO fw=0.2 bat=80 lefty=0 path=si" as a map. */
fun parseM5Info(line: String): Map<String, String> =
    if (!line.startsWith("INFO")) emptyMap()
    else line.substring(4).trim().split(" ").mapNotNull { it.split("=", limit = 2).takeIf { f -> f.size == 2 }?.let { f -> f[0] to f[1] } }.toMap()

fun faceLabel(deg: Double) = if (Math.abs(deg) < 0.25) "Cuadrada" else if (deg > 0) "Cerrada" else "Abierta"

/** Within 1° is good, up to 2.5° is near, beyond is out. */
fun faceBand(deg: Double) = Math.abs(deg).let { if (it <= 1.0) Band.GOOD else if (it <= 2.5) Band.NEAR else Band.OUT }

fun pathLabel(deg: Double) = if (Math.abs(deg) < 0.5) "Recto" else if (deg > 0) "Fuera-dentro" else "Dentro-fuera"

/** Within 2° is good, up to 4° is near, beyond is out. */
fun pathBand(deg: Double) = Math.abs(deg).let { if (it <= 2.0) Band.GOOD else if (it <= 4.0) Band.NEAR else Band.OUT }

/** The head seen from above (m): along the target line (+ to the target), side (+ left). Sent by the watch as "top|impact|mm,mm;…". */
class Trace(val along: List<Double>, val side: List<Double>, val top: Int, val impact: Int, val leftHanded: Boolean = false) {
    companion object {
        fun parse(s: String?): Trace? = try {
            val f = s!!.split("|"); val (t, i, pts) = f
            val xy = pts.split(";").map { it.split(",").let { (a, b) -> a.toDouble() / 1000 to b.toDouble() / 1000 } }
            Trace(xy.map { it.first }, xy.map { it.second }, t.toInt(), i.toInt(), f.getOrNull(3) == "L").takeIf { it.along.size > 2 && it.impact in it.along.indices }
        } catch (_: Exception) { null }
    }
}

/** The clubs in bag order, as the watch offers them. */
val CLUBS = listOf("Driver", "Madera 3", "Madera 5", "Híbrido", "Hierro 4", "Hierro 5", "Hierro 6", "Hierro 7",
    "Hierro 8", "Hierro 9", "PW", "GW", "SW", "LW")

/**
 * A shot measured on the watch (Distancias): hole, number on the hole, from and to (lat/lon; to
 * missing = not measured), club ("" = not chosen), time, and whether a swing marked it (else by hand).
 */
data class Shot(val hole: Int, val n: Int, val fromLat: Double, val fromLon: Double,
                val toLat: Double?, val toLon: Double?, val club: String, val ts: Long, val auto: Boolean) {
    val metres: Int? get() = if (toLat == null || toLon == null) null else distM(fromLat, fromLon, toLat, toLon).toInt()
}

/** Metres between two points (equirectangular, plenty for a golf hole). */
fun distM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val k = Math.cos(Math.toRadians((lat1 + lat2) / 2))
    return Math.hypot((lon2 - lon1) * k * 111_320.0, (lat2 - lat1) * 111_320.0)
}

fun parseShots(s: String): List<Shot> = s.split(";").filter { it.isNotBlank() }.mapNotNull { r ->
    val f = r.split(",")
    try {
        Shot(f[0].toInt(), f[1].toInt(), f[2].toDouble(), f[3].toDouble(), f[4].toDoubleOrNull(), f[5].toDoubleOrNull(),
            f[6], f[7].toLong(), f[8] == "1")
    } catch (_: Exception) { null }
}

/** Distances of one club over the measured shots. */
data class ClubStat(val club: String, val avg: Int, val min: Int, val max: Int, val n: Int)

fun clubStats(shots: List<Shot>): List<ClubStat> =
    shots.filter { it.club.isNotEmpty() && it.metres != null }.groupBy { it.club }
        .map { (c, v) -> val m = v.map { it.metres!! }; ClubStat(c, m.average().toInt(), m.min(), m.max(), m.size) }
        .sortedBy { CLUBS.indexOf(it.club).let { i -> if (i < 0) 99 else i } }
