package golf.tempo

import android.content.Context

/** Player settings and the swing history, kept on the watch. */
class Settings(ctx: Context) {
    private val p = ctx.getSharedPreferences("golf", Context.MODE_PRIVATE)

    var minRatio: Double
        get() = p.getFloat("minRatio", 2.5f).toDouble()
        set(v) { p.edit().putFloat("minRatio", v.toFloat()).apply() }
    var maxRatio: Double
        get() = p.getFloat("maxRatio", 3.5f).toDouble()
        set(v) { p.edit().putFloat("maxRatio", v.toFloat()).apply() }
    /** Tournament mode: swing analysis is off and the motion sensors are not read at all. */
    var tournament: Boolean
        get() = p.getBoolean("tournament", false)
        set(v) { p.edit().putBoolean("tournament", v).apply() }
    var stillDps: Double
        get() = p.getFloat("stillDps", 15f).toDouble()
        set(v) { p.edit().putFloat("stillDps", v.toFloat()).apply() }
    var minPeakDps: Double
        get() = p.getFloat("minPeakDps", 650f).toDouble()
        set(v) { p.edit().putFloat("minPeakDps", v.toFloat()).apply() }

    val detector get() = DetectorConfig(stillDps, minPeakDps)

    /** Putt: the face sign is flipped for left-handed players. */
    var leftHanded: Boolean
        get() = p.getBoolean("leftHanded", false)
        set(v) { p.edit().putBoolean("leftHanded", v).apply() }

    /** Putt path calibration: raw direction of a straight putt (deg) and its spread; NaN = not calibrated. */
    var pathOffset: Double
        get() = p.getString("pathOffset", null)?.toDoubleOrNull() ?: Double.NaN
        set(v) { p.edit().putString("pathOffset", if (v.isNaN()) null else v.toString()).apply() }
    var pathSpread: Double
        get() = p.getString("pathSpread", null)?.toDoubleOrNull() ?: Double.NaN
        set(v) { p.edit().putString("pathSpread", if (v.isNaN()) null else v.toString()).apply() }

    fun putts(): MutableList<Putt> = parsePutts(p.getString("putts", "") ?: "")

    fun savePutts(list: List<Putt>, ctx: Context? = null) {
        val text = encodePutts(list.takeLast(300))
        p.edit().putString("putts", text).apply()
        ctx?.let { PhoneSync.pushPutts(it, text) }
    }

    /** Greens the player assigned to hole numbers: "ref:lat,lon;..." */
    fun assignedGreens(): Map<Int, List<LatLon>> =
        (p.getString("greens", "") ?: "").split(";").filter { it.isNotBlank() }.mapNotNull {
            try { val (r, ll) = it.split(":"); val (a, b) = ll.split(","); r.toInt() to LatLon(a.toDouble(), b.toDouble()) } catch (_: Exception) { null }
        }.groupBy({ it.first }, { it.second })

    /** Assigns the green centred at c to hole ref (replacing an earlier assignment of that green). */
    fun assignGreen(ref: Int, c: LatLon) {
        val keep = (p.getString("greens", "") ?: "").split(";").filter { it.isNotBlank() }.filter { e ->
            try { val (a, b) = e.substringAfter(":").split(","); dist(LatLon(a.toDouble(), b.toDouble()), c) > 5 } catch (_: Exception) { false }
        }
        p.edit().putString("greens", (keep + "$ref:${c.lat},${c.lon}").joinToString(";")).apply()
    }

    /** Shots of the round being played (Distancias). */
    fun shots(): MutableList<Shot> = parseShots(p.getString("shots", "") ?: "")
    fun saveShots(list: List<Shot>, ctx: Context? = null) {
        val enc = encodeShots(list)
        p.edit().putString("shots", enc).apply()
        ctx?.let { PhoneSync.pushShots(it, enc) }
    }

    fun swings(): MutableList<Swing> =
        (p.getString("swings", "") ?: "").split(";").filter { it.isNotBlank() }.mapNotNull {
            val f = it.split(",")
            try { Swing(f[0].toInt(), f[1].toInt(), f[2].toInt(), f.getOrNull(3) != "0", f.getOrNull(4) == "1", f.getOrNull(5)?.toLongOrNull() ?: 0) } catch (_: Exception) { null }
        }.toMutableList()

    fun saveSwings(list: List<Swing>, ctx: Context? = null) {
        val text = encodeSwings(list.takeLast(200))
        p.edit().putString("swings", text).apply()
        ctx?.let { PhoneSync.pushSwings(it, text, minRatio, maxRatio) }
    }

    /** One-time move of the swings saved by versions up to 0.5. */
    fun migrate(ctx: Context) {
        if (p.contains("swings")) return
        val old = ctx.getSharedPreferences("TempoActivity", Context.MODE_PRIVATE).getString("s", "") ?: ""
        if (old.isNotBlank()) p.edit().putString("swings", old.split(";").filter { it.isNotBlank() }.joinToString(";") { "$it,0,0" }).apply()
    }
}

/** Same text format on watch and phone: back,down,peak,topClear,impactByAccel,ts;... */
fun encodeSwings(list: List<Swing>) = list.joinToString(";") {
    "${it.backMs},${it.downMs},${it.peakDps},${if (it.topClear) 1 else 0},${if (it.impactByAccel) 1 else 0},${it.ts}"
}
