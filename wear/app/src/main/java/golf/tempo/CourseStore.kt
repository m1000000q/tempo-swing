package golf.tempo

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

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

    /** Downloads and stores a course; returns how many holes it has, or null on network failure. */
    fun download(ctx: Context, id: String, centre: LatLon, radius: Int): Int? {
        val text = fetch(overpassQuery(centre, radius)) ?: return null
        val holes = try { parseCourse(text).holes.size } catch (_: Exception) { return null }
        file(ctx, id).writeText(text)
        return holes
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

    private fun fetch(query: String): String? {
        val body = "data=" + URLEncoder.encode(query, "UTF-8")
        for (host in listOf("https://overpass-api.de/api/interpreter", "https://overpass.kumi.systems/api/interpreter")) {
            try {
                val c = URL(host).openConnection() as HttpURLConnection
                c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15000; c.readTimeout = 60000
                c.setRequestProperty("User-Agent", "GolfWatch/0.3 (Wear OS golf app)")
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                c.outputStream.use { it.write(body.toByteArray()) }
                if (c.responseCode == 200) return c.inputStream.bufferedReader().readText()
            } catch (_: Exception) {}
        }
        return null
    }
}
