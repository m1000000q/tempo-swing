package golf.tempo

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

class GpsActivity : Activity(), LocationListener {
    private val green = Color.rgb(47, 191, 107)
    private val flag = Color.rgb(255, 210, 63)
    private val grey = Color.rgb(160, 175, 165)

    private lateinit var lm: LocationManager
    private lateinit var holeTv: TextView
    private lateinit var centreTv: TextView
    private lateinit var fbTv: TextView
    private lateinit var hazTv: TextView
    private lateinit var shotTv: TextView
    private lateinit var statusTv: TextView

    private var course: Course? = null
    private var holeRef = 1
    private var here: LatLon? = null
    private var accuracy = 0f
    private var shotFrom: LatLon? = null
    private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lm = getSystemService(LOCATION_SERVICE) as LocationManager
        fun tv(size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
            textSize = size; setTextColor(color); gravity = Gravity.CENTER
            if (bold) typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        }
        holeTv = tv(15f, Color.WHITE, true)
        centreTv = tv(52f, green, true).apply { text = "–" }
        fbTv = tv(15f, Color.WHITE, true)
        hazTv = tv(13f, flag)
        shotTv = tv(13f, Color.WHITE).apply { text = "Tocá abajo: medir golpe" }
        statusTv = tv(11f, grey)

        // Left / right halves of the hole row change hole.
        val prev = tv(22f, grey, true).apply { text = "‹"; setPadding(24, 0, 24, 0); setOnClickListener { step(-1) } }
        val next = tv(22f, grey, true).apply { text = "›"; setPadding(24, 0, 24, 0); setOnClickListener { step(1) } }
        val holeRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(prev); addView(holeTv); addView(next)
        }
        shotTv.setOnClickListener { markShot() }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            val pad = (resources.displayMetrics.widthPixels * 0.1).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
            listOf(holeRow, centreTv, fbTv, hazTv, shotTv, statusTv).forEach { addView(it) }
            setOnLongClickListener { course = null; cacheFile().delete(); here?.let { load(it) }; true }
        }
        setContentView(root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        render()
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 1)
        } else start()
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        if (r.firstOrNull() == PackageManager.PERMISSION_GRANTED) start()
        else statusTv.text = "Sin permiso de ubicación"
    }

    @Suppress("MissingPermission")
    private fun start() {
        try { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this) }
        catch (e: Exception) { statusTv.text = "GPS no disponible" }
    }

    override fun onPause() { super.onPause(); lm.removeUpdates(this) }

    override fun onLocationChanged(l: Location) {
        val p = LatLon(l.latitude, l.longitude)
        val first = here == null
        here = p; accuracy = l.accuracy
        if (course == null && !loading) {
            val cached = readCache(p)
            if (cached != null) { course = cached; pickHole(p) } else load(p)
        } else if (first) pickHole(p)
        autoAdvance(p)
        render()
    }

    private fun pickHole(p: LatLon) { course?.nearestHole(p)?.let { holeRef = it.ref } }

    /** Walking onto the next tee moves to the next hole. */
    private fun autoAdvance(p: LatLon) {
        val nxt = course?.hole(holeRef + 1) ?: return
        if (dist(p, nxt.tee) < 25) holeRef = nxt.ref
    }

    private fun step(d: Int) {
        val c = course ?: return
        val refs = c.holes.map { it.ref }.distinct().sorted()
        if (refs.isEmpty()) return
        val i = refs.indexOf(holeRef).let { if (it < 0) 0 else it }
        holeRef = refs[(i + d + refs.size) % refs.size]
        render()
    }

    private fun markShot() { shotFrom = if (shotFrom == null) here else null; render() }

    private fun render() {
        val p = here
        statusTv.text = when {
            loading -> "Cargando campo…"
            p == null -> "Buscando GPS…"
            course == null -> "Sin datos del campo"
            course!!.holes.isEmpty() -> "Campo sin hoyos en OpenStreetMap"
            else -> "GPS ±${accuracy.toInt()} m · © OpenStreetMap"
        }
        val h = course?.let { c -> p?.let { pos -> c.holes.filter { it.ref == holeRef }.minByOrNull { dist(pos, it.pin) } } }
        holeTv.text = if (h == null) "Hoyo –" else "Hoyo ${h.ref}" + (h.par?.let { " · Par $it" } ?: "")
        if (h == null || p == null) { centreTv.text = "–"; fbTv.text = ""; hazTv.text = "" }
        else {
            val y = yardage(h, p)
            centreTv.text = "${y.centre}"
            fbTv.text = if (y.front != null && y.back != null) "F ${y.front}   ·   B ${y.back}" else "al centro (m)"
            hazTv.text = y.hazards.joinToString("\n") { "${it.label} ${it.front} / ${it.back}" }
        }
        val s = shotFrom
        shotTv.text = if (s == null || p == null) "Tocá acá: medir golpe" else "Golpe: ${dist(s, p).toInt()} m (tocá para cerrar)"
    }

    // --- course data: OpenStreetMap via Overpass, cached on the watch ---
    private fun cacheFile() = File(filesDir, "course.json")

    private fun readCache(p: LatLon): Course? = try {
        val f = cacheFile()
        if (!f.exists()) null else parseCourse(f.readText()).takeIf { c -> c.holes.isNotEmpty() && c.holes.any { dist(p, it.pin) < 3000 } }
    } catch (_: Exception) { null }

    private fun load(p: LatLon) {
        loading = true; render()
        thread {
            val body = "data=" + URLEncoder.encode(overpassQuery(p), "UTF-8")
            var text: String? = null
            for (host in listOf("https://overpass-api.de/api/interpreter", "https://overpass.kumi.systems/api/interpreter")) {
                try {
                    val c = URL(host).openConnection() as HttpURLConnection
                    c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 15000; c.readTimeout = 45000
                    c.setRequestProperty("User-Agent", "TempoSwing/0.2 (Wear OS golf app)")
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    c.outputStream.use { it.write(body.toByteArray()) }
                    if (c.responseCode == 200) { text = c.inputStream.bufferedReader().readText(); break }
                } catch (_: Exception) {}
            }
            runOnUiThread {
                loading = false
                val t = text
                if (t == null) statusTv.text = "Sin conexión. Mantené apretado para reintentar"
                else {
                    try { course = parseCourse(t); cacheFile().writeText(t); pickHole(p) } catch (_: Exception) { course = Course(emptyList()) }
                    render()
                }
            }
        }
    }

    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) { statusTv.text = "Activá la ubicación" }
}
