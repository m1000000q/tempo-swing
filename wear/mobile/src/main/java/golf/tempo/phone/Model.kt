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
