package golf.tempo

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException

/** A course the player can download at home, before going to play. */
data class KnownCourse(val id: String, val name: String, val centre: LatLon, val radius: Int)

val KNOWN_COURSES = listOf(
    KnownCourse("cng", "Centro Nacional", LatLon(40.4970, -3.7270), 2000),
    KnownCourse("olivar", "Olivar de la Hinojosa", LatLon(40.4630, -3.6170), 2000),
    KnownCourse("barberan", "Barberán y Collar", LatLon(40.3700, -3.7800), 2500),
)

/** Course data from OpenStreetMap (via Overpass), kept as files on the watch so play works offline. */
object CourseStore {
    private fun dir(ctx: Context) = File(ctx.filesDir, "courses").apply { mkdirs() }
    fun file(ctx: Context, id: String) = File(dir(ctx), "$id.json")

    /** Result of a download: number of holes, or why it failed. */
    data class Result(val holes: Int?, val error: String?)

    /** Downloads and stores a course. */
    fun download(ctx: Context, id: String, centre: LatLon, radius: Int): Result {
        val (text, err) = fetch(overpassQuery(centre, radius))
        if (text == null) return Result(null, err)
        val holes = try { parseCourse(text).holes.size } catch (_: Exception) { return Result(null, "Respuesta inválida") }
        if (holes > 0 || !file(ctx, id).exists()) file(ctx, id).writeText(text)
        return Result(holes, null)
    }

    fun holesIn(ctx: Context, id: String): Int? = try {
        file(ctx, id).takeIf { it.exists() }?.let { parseCourse(it.readText()).holes.size }
    } catch (_: Exception) { null }

    /** Every stored course merged; holes from different courses are told apart by distance. */
    fun loadAll(ctx: Context): Course {
        val holes = dir(ctx).listFiles { f -> f.name.endsWith(".json") }.orEmpty().flatMap { f ->
            try { parseCourse(f.readText()).holes } catch (_: Exception) { emptyList() }
        }
        return Course(holes.sortedBy { it.ref })
    }

    /**
     * The public Overpass servers limit how often one device may ask: on "busy" (429/504) wait and
     * retry, alternating between two servers. Returns the text, or null and a reason for the player.
     */
    private fun fetch(query: String): Pair<String?, String?> {
        val body = "data=" + URLEncoder.encode(query, "UTF-8")
        val hosts = listOf("https://overpass-api.de/api/interpreter", "https://overpass.kumi.systems/api/interpreter")
        var reason = "Sin conexión"
        for (attempt in 0 until 4) {
            val host = hosts[attempt % hosts.size]
            try {
                val c = URL(host).openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15000; c.readTimeout = 70000
                c.setRequestProperty("User-Agent", "GolfWatch/0.6 (Wear OS golf app)")
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                c.outputStream.use { it.write(body.toByteArray()) }
                val code = c.responseCode
                if (code == 200) return c.inputStream.bufferedReader().readText() to null
                reason = if (code == 429 || code == 504) "Servidor ocupado ($code)" else "Error del servidor ($code)"
            } catch (_: UnknownHostException) { reason = "Sin internet"
            } catch (_: SocketTimeoutException) { reason = "Tiempo agotado"
            } catch (_: Exception) { reason = "Sin conexión" }
            Thread.sleep(4000L * (attempt + 1))
        }
        return null to reason
    }
}
