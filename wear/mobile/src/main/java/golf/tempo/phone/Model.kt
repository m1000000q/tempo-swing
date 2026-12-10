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
                val pathDeg: Double = Double.NaN)

fun parsePutts(s: String): List<Putt> = s.split(";").filter { it.isNotBlank() }.mapNotNull {
    val f = it.split(",")
    try { Putt(f[0].toDouble(), f[1].toDouble(), f[2].toDouble(), f[3].toDouble(), f[4].toInt(), f[5].toInt(), f[6].toLong(),
        f.getOrNull(8)?.toDoubleOrNull() ?: Double.NaN) } catch (_: Exception) { null }
}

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
