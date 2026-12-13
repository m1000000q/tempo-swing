package golf.tempo

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.graphics.Color
import android.graphics.Typeface
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlin.concurrent.thread

class GpsActivity : Activity(), LocationListener, SensorEventListener {
    private val green = Color.rgb(47, 191, 107)
    private val flag = Color.rgb(255, 210, 63)
    private val grey = Color.rgb(160, 175, 165)

    private lateinit var lm: LocationManager
    private lateinit var holeTv: TextView
    private lateinit var centreTv: TextView
    private lateinit var fbTv: TextView
    private lateinit var hazTv: TextView
    private lateinit var shotTv: TextView
    private lateinit var assignTv: TextView
    private lateinit var statusTv: TextView

    private var course: Course? = null
    private var holeRef = 1
    private var here: LatLon? = null
    private var accuracy = 0f
    private lateinit var settings: Settings
    private lateinit var tracker: ShotTracker
    private lateinit var sm: SensorManager
    private lateinit var detector: SwingDetector
    private var loading = false
    private var asked = false
    private var startedAt = 0L
    private var fixAt = 0L
    private var fixAtWall = 0L
    private var source = ""
    private var satsUsed = 0
    private var satsSeen = 0
    private var locationOff = false
    private val ui = Handler(Looper.getMainLooper())
    private val tick = object : Runnable { override fun run() { render(); ui.postDelayed(this, 1000) } }
    private val fusedCb = object : LocationCallback() {
        override fun onLocationResult(r: LocationResult) { r.lastLocation?.let { onLocationChanged(it) } }
    }
    private val gnssCb = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(st: GnssStatus) {
            satsSeen = st.satelliteCount
            satsUsed = (0 until st.satelliteCount).count { st.usedInFix(it) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lm = getSystemService(LOCATION_SERVICE) as LocationManager
        settings = Settings(this)
        tracker = ShotTracker(settings.shots())
        sm = getSystemService(SENSOR_SERVICE) as SensorManager
        // Each full swing marks a shot where the player stands (putts are far too slow to count).
        detector = SwingDetector(settings.detector, onSwing = { runOnUiThread { markShot(auto = true) } })
        fun tv(size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
            textSize = size; setTextColor(color); gravity = Gravity.CENTER
            if (bold) typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        }
        holeTv = tv(15f, Color.WHITE, true)
        centreTv = tv(52f, green, true).apply { text = "–" }
        fbTv = tv(15f, Color.WHITE, true)
        hazTv = tv(13f, flag)
        shotTv = tv(13f, Color.WHITE).apply { setPadding(0, 6, 0, 6) }
        statusTv = tv(11f, grey)
        assignTv = tv(13f, flag, true).apply { setPadding(0, 6, 0, 6); setOnClickListener { assignGreen() } }

        // Left / right halves of the hole row change hole.
        val prev = tv(22f, grey, true).apply { text = "‹"; setPadding(24, 0, 24, 0); setOnClickListener { step(-1) } }
        val next = tv(22f, grey, true).apply { text = "›"; setPadding(24, 0, 24, 0); setOnClickListener { step(1) } }
        val holeRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(prev); addView(holeTv); addView(next)
        }
        shotTv.setOnClickListener { markShot(auto = false) }
        shotTv.setOnLongClickListener { startActivity(Intent(this, ShotsActivity::class.java)); true }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            val pad = (resources.displayMetrics.widthPixels * 0.1).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
            listOf(holeRow, centreTv, fbTv, hazTv, assignTv, shotTv, statusTv).forEach { addView(it) }
            setOnLongClickListener { course = null; here?.let { load(it) }; true }
        }
        setContentView(root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        render()
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            if (!asked) { asked = true; requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1) }
            else statusTv.text = "Sin permiso de ubicación: Ajustes › Apps › Golf › Permisos"
        } else start()
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        if (r.firstOrNull() == PackageManager.PERMISSION_GRANTED) start()
        else statusTv.text = "Sin permiso de ubicación"
    }

    /**
     * Listens to every location source at once: Google's fused location (uses the phone's GPS over
     * Bluetooth, Wi-Fi and the watch's own GPS) plus the watch's GPS and network providers directly.
     * A cold watch GPS can take minutes for a first fix; the other sources answer in seconds.
     */
    @Suppress("MissingPermission")
    private fun start() {
        startedAt = SystemClock.elapsedRealtime()
        locationOff = !lm.isLocationEnabled
        for (prov in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, "fused", LocationManager.PASSIVE_PROVIDER)) {
            try { lm.getLastKnownLocation(prov)?.let { if (System.currentTimeMillis() - it.time < 10 * 60_000) onLocationChanged(it) } } catch (_: Exception) {}
        }
        try {
            LocationServices.getFusedLocationProviderClient(this).requestLocationUpdates(
                LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L).setMinUpdateIntervalMillis(500L).build(),
                fusedCb, Looper.getMainLooper())
        } catch (_: Exception) {}
        for (prov in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try { if (lm.allProviders.contains(prov)) lm.requestLocationUpdates(prov, 1000L, 0f, this) } catch (_: Exception) {}
        }
        try { lm.registerGnssStatusCallback(gnssCb, ui) } catch (_: Exception) {}
        // The list screen may have changed clubs or deleted shots.
        tracker.shots.clear(); tracker.shots.addAll(settings.shots())
        detector.config = settings.detector; detector.reset()
        sm.unregisterListener(this)
        sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sm.registerListener(this, it, 5000) }
        sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, 5000) }
        ui.removeCallbacks(tick); ui.post(tick)
    }

    override fun onPause() {
        super.onPause()
        lm.removeUpdates(this)
        try { LocationServices.getFusedLocationProviderClient(this).removeLocationUpdates(fusedCb) } catch (_: Exception) {}
        try { lm.unregisterGnssStatusCallback(gnssCb) } catch (_: Exception) {}
        sm.unregisterListener(this)
        ui.removeCallbacks(tick)
    }

    override fun onSensorChanged(e: SensorEvent) {
        val t = e.timestamp / 1e6
        if (e.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            detector.feedAccel(t, e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble()); return
        }
        val k = 57.29578
        detector.feed(t, e.values[0] * k, e.values[1] * k, e.values[2] * k)
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    override fun onLocationChanged(l: Location) {
        // Keep a precise fix rather than overwrite it with a rough Wi-Fi/cell one arriving just after.
        val now = SystemClock.elapsedRealtime()
        if (here != null && now - fixAt < 5000 && l.accuracy > accuracy * 2 && l.accuracy > 20) return
        fixAt = now; fixAtWall = System.currentTimeMillis(); locationOff = false
        source = when (l.provider) { LocationManager.GPS_PROVIDER -> "GPS reloj"; LocationManager.NETWORK_PROVIDER -> "Wi‑Fi/red"; else -> "combinada" }
        val p = LatLon(l.latitude, l.longitude)
        val first = here == null
        here = p; accuracy = l.accuracy
        if (course == null && !loading) {
            val cached = stored(p)
            if (cached != null) { course = cached; pickHole(p) } else load(p)
        } else if (first) pickHole(p)
        autoAdvance(p)
        val g = currentHole(p)?.green
        val onGreen = if (g != null) insidePoly(p, g.poly) else course?.greens?.any { insidePoly(p, it.poly) } == true
        val before = tracker.lastClosed()
        tracker.fix(System.currentTimeMillis(), p, l.accuracy, onGreen)
        if (tracker.lastClosed() !== before) { settings.saveShots(tracker.shots, this); buzz(60) }
        render()
    }

    private fun currentHole(p: LatLon) = course?.holes?.filter { it.ref == holeRef }?.minByOrNull { dist(p, it.pin) }

    private fun buzz(ms: Long) {
        try { @Suppress("DEPRECATION") (getSystemService(VIBRATOR_SERVICE) as android.os.Vibrator).vibrate(android.os.VibrationEffect.createOneShot(ms, 200)) } catch (_: Exception) {}
    }

    private fun pickHole(p: LatLon) { course?.nearestHole(p)?.let { holeRef = it.ref } }

    /** Walking onto the next tee moves to the next hole. */
    private fun autoAdvance(p: LatLon) {
        val nxt = course?.hole(holeRef + 1, p) ?: return
        if (dist(p, nxt.tee) < 25) holeRef = nxt.ref
    }

    private fun step(d: Int) {
        val c = course ?: return
        val pos = here
        val near = if (pos == null) c.holes else c.holes.filter { dist(pos, it.pin) < 1500 }
        // Courses whose holes are not in the map (only greens): offer 1-18 so the player can assign them.
        val refs = near.filter { !it.assignedByPlayer }.map { it.ref }.distinct().sorted().ifEmpty { (1..18).toList() }
        val i = refs.indexOf(holeRef).let { if (it < 0) 0 else it }
        holeRef = refs[(i + d + refs.size) % refs.size]
        render()
    }

    private fun assignGreen() {
        val p = here ?: return; val c = course ?: return
        val g = greenAt(c.greens, p) ?: return
        Settings(this).assignGreen(holeRef, g.centre)
        course = CourseStore.loadAll(this)
        try { @Suppress("DEPRECATION") (getSystemService(VIBRATOR_SERVICE) as android.os.Vibrator).vibrate(android.os.VibrationEffect.createOneShot(120, 255)) } catch (_: Exception) {}
        render()
    }

    /** A shot from here: closes the previous one (its distance) and starts a new one. */
    private fun markShot(auto: Boolean) {
        val p = here ?: return
        if (!auto && System.currentTimeMillis() - fixAtWall > 15_000) return
        val par = currentHole(p)?.par
        val before = tracker.shots.size
        tracker.swing(System.currentTimeMillis(), holeRef, par, auto)
        settings.saveShots(tracker.shots, this)
        if (tracker.shots.size > before) buzz(if (auto) 40 else 80)
        render()
    }

    private fun render() {
        val p = here
        val secs = if (startedAt == 0L) 0 else ((SystemClock.elapsedRealtime() - startedAt) / 1000).toInt()
        val age = if (fixAt == 0L) 0 else ((SystemClock.elapsedRealtime() - fixAt) / 1000).toInt()
        statusTv.text = when {
            locationOff && p == null -> "Ubicación apagada: Ajustes › Ubicación"
            loading -> "Cargando campo…"
            p == null -> "Buscando ubicación… ${secs}s\nSatélites $satsUsed/$satsSeen"
            age > 15 -> "Sin señal hace ${age}s · sat $satsUsed/$satsSeen"
            course == null -> "Sin datos del campo"
            course!!.holes.isEmpty() && course!!.greens.isEmpty() -> "Campo sin datos en OpenStreetMap"
            else -> "±${accuracy.toInt()} m · $source · © OSM"
        }
        val h = course?.let { c -> p?.let { pos -> c.holes.filter { it.ref == holeRef }.minByOrNull { dist(pos, it.pin) } } }
        holeTv.text = if (h == null) "Hoyo –" else "Hoyo ${h.ref}" + (h.par?.let { " · Par $it" } ?: "")
        val c0 = course
        val far = if (p == null || c0 == null) null else
            (c0.holes.map { dist(p, it.pin) } + c0.greens.map { dist(p, it.centre) }).minOrNull()?.takeIf { it > 1500 }
        val onGreen = if (p == null || c0 == null) null else greenAt(c0.greens, p)
        assignTv.text = if (far == null && onGreen != null && onGreen !== h?.green && c0!!.holes.none { !it.assignedByPlayer && it.green === onGreen })
            "Tocá: este green es el $holeRef" else ""
        if (far != null) {
            holeTv.text = "Lejos del campo"
            centreTv.text = String.format(java.util.Locale("es", "ES"), "%.1f km", far / 1000)
            fbTv.text = "al green más cercano"; hazTv.text = ""
        } else if (h == null && p != null && c0 != null && c0.greens.isNotEmpty()) {
            // Hole not known here yet: distance to the nearest green, and a hint to assign it.
            val g = c0.greens.minBy { dist(p, it.centre) }
            centreTv.text = "${dist(p, g.centre).toInt()}"
            fbTv.text = "green más cercano"
            hazTv.text = "Hoyo $holeRef sin datos: parate en su green y asignalo"
        } else if (h == null || p == null) { centreTv.text = "–"; fbTv.text = ""; hazTv.text = "" }
        else {
            val y = yardage(h, p)
            centreTv.text = "${y.centre}"
            fbTv.text = if (y.front != null && y.back != null) "F ${y.front}   ·   B ${y.back}" else "al centro (m)"
            hazTv.text = y.hazards.joinToString("\n") { "${it.label} ${it.front} / ${it.back}" }
        }
        val o = tracker.open
        val last = tracker.lastClosed()?.takeIf { it.hole == holeRef || o == null }
        val lastTxt = last?.let { "${it.club.ifEmpty { "Golpe ${it.n}" }} ${it.metres} m" }
        shotTv.text = when {
            o != null && o.hole == holeRef -> "Golpe ${o.n}${if (o.club.isNotEmpty()) " · ${o.club}" else ""}: ${tracker.live() ?: 0} m…" +
                (lastTxt?.let { "\nÚltimo: $it" } ?: "")
            lastTxt != null -> "Último: $lastTxt"
            else -> "Tocá: marcar golpe\nmantené: golpes"
        }
    }

    // --- course data: downloaded courses first, else fetch around the player ---
    private fun stored(p: LatLon): Course? =
        CourseStore.loadAll(this).takeIf { c -> c.holes.any { dist(p, it.pin) < 3000 } || c.greens.any { dist(p, it.centre) < 3000 } }

    private fun load(p: LatLon) {
        loading = true; render()
        thread {
            val r = CourseStore.download(this, "aqui", p, 2500)
            runOnUiThread {
                loading = false
                if (r.holes == null) statusTv.text = "${r.error}. Mantené apretado para reintentar"
                else { course = CourseStore.loadAll(this); pickHole(p); render() }
            }
        }
    }

    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) { locationOff = !lm.isLocationEnabled; render() }
}
