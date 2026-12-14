package golf.tempo.phone

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Reads what the watch app syncs (swings and raw sensor data) and shows the session: summary with
 * dials against a reference, the ratio of every swing, and one swing in detail against the player's
 * average swing.
 */
class MainActivity : Activity(), DataClient.OnDataChangedListener {
    private lateinit var status: TextView
    private lateinit var body: LinearLayout
    private lateinit var bg: android.widget.ImageView
    private var swings: List<Swing> = emptyList()
    private val raws = HashMap<Long, Raw>()
    private var min = 2.5
    private var max = 3.5
    private var updated = 0L
    private var sel = -1
    private var avg: DoubleArray? = null
    /** 0 = swing tempo, 1 = putt, 2 = shots on the course. */
    private var mode = 0
    private var shots: List<Shot> = emptyList()
    private var shotsUpdated = 0L
    /** Putts shown: what the watch sent minus the ones discarded on the phone. */
    private var putts: List<Putt> = emptyList()
    private var allPutts: List<Putt> = emptyList()
    private val prefs by lazy { getSharedPreferences("putt", MODE_PRIVATE) }
    /** Putts discarded on the phone (a bad swing, the sensor left on), by putt time. */
    private val discarded by lazy { HashSet(prefs.getStringSet("discarded", emptySet())!!.mapNotNull { it.toLongOrNull() }) }

    /** Putts from the watch; the M5's come from [m5]. Both are shown together, by time. */
    private var watchPutts: List<Putt> = emptyList()
    private val m5Traces = HashMap<Long, Trace>()
    private val m5 by lazy { M5Link(this) { onM5() } }
    private var m5Asked = false

    private fun mergePutts() {
        val fromM5 = m5.putts()
        m5Traces.clear(); fromM5.forEach { (p, t) -> if (t != null) m5Traces[p.ts] = t }
        val keepSel = putts.getOrNull(puttSel)?.ts
        val wasLast = puttSel == putts.lastIndex
        setPutts((watchPutts + fromM5.map { it.first }).sortedBy { it.ts })
        if (!wasLast && keepSel != null) putts.indexOfFirst { it.ts == keepSel }.takeIf { it >= 0 }?.let { puttSel = it }
        else puttSel = putts.lastIndex
    }

    private fun onM5() {
        val n = allPutts.size
        mergePutts()
        if (allPutts.size != n && puttUpdated == 0L) puttUpdated = System.currentTimeMillis()
        if (mode == 1) render()
    }

    private val blePerms get() = if (android.os.Build.VERSION.SDK_INT >= 31)
        arrayOf(android.Manifest.permission.BLUETOOTH_SCAN, android.Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
    private fun hasBlePerms() = blePerms.all { checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }

    /** Connects to the M5 while the app is open; asks for Bluetooth permission once, the rest from the M5 card. */
    private fun startM5(ask: Boolean) {
        if (!packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_BLUETOOTH_LE)) return
        if (hasBlePerms()) m5.start()
        else if (ask) requestPermissions(blePerms, 7)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode == 7 && hasBlePerms()) m5.start()
        if (mode == 1) render()
    }

    private fun setPutts(list: List<Putt>) {
        allPutts = list; putts = list.filter { it.ts == 0L || it.ts !in discarded }
        if (puttSel !in putts.indices) puttSel = putts.lastIndex
    }

    private fun saveDiscarded() { prefs.edit().putStringSet("discarded", discarded.map { it.toString() }.toSet()).apply() }

    private fun askDiscard(i: Int) {
        val pt = putts[i]
        android.app.AlertDialog.Builder(this)
            .setTitle("¿Descartar el putt ${i + 1}?")
            .setMessage("Deja de contar en las medias, los gráficos y la exportación. Lo podés recuperar al final de la página.")
            .setPositiveButton("Descartar") { _, _ -> discarded.add(pt.ts); saveDiscarded(); setPutts(allPutts); render() }
            .setNegativeButton("Cancelar", null)
            .show()
    }
    /** Raw data per movement: csv and, for discarded ones, the reason. */
    private val puttRaws = HashMap<Long, Pair<String, String?>>()
    /** Head traces of the putts that still have raw data on the watch, by putt time. */
    private val puttTraces = HashMap<Long, Trace>()
    /** Play the trace back when it is shown (off for screenshots). */
    private var replay = true
    private var puttUpdated = 0L
    private var puttSel = -1
    private lateinit var title: TextView
    private lateinit var tabs: LinearLayout

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Number) = (v.toFloat() * d).toInt()
    private val bold = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(0, 150, 120)
        window.navigationBarColor = Color.rgb(5, 25, 55)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(18), dp(16), dp(32)) }
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                title = text("Tempo", 32f, Color.WHITE, bold)
                addView(title)
                status = text("Buscando datos del reloj…", 13f, Color.argb(210, 255, 255, 255))
                addView(status)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(pill("Actualizar", filled = false) { load() })
        })
        tabs = LinearLayout(this).apply { setPadding(0, dp(14), 0, 0) }
        col.addView(tabs)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(body)
        bg = android.widget.ImageView(this).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; setBackgroundColor(Color.rgb(0, 77, 122)) }
        setContentView(android.widget.FrameLayout(this).apply {
            addView(bg, -1, -1)
            addView(ScrollView(this@MainActivity).apply { addView(col) }, -1, -1)
        })
        val dm = resources.displayMetrics
        Thread {
            val b = grainyGradient(dm.widthPixels / 2, dm.heightPixels / 2).let { Bitmap.createScaledBitmap(it, dm.widthPixels, dm.heightPixels, true) }
            val grain = grainyGrainOnly(dm.widthPixels, dm.heightPixels)
            runOnUiThread { bg.setImageDrawable(android.graphics.drawable.LayerDrawable(arrayOf(
                android.graphics.drawable.BitmapDrawable(resources, b), android.graphics.drawable.BitmapDrawable(resources, grain)))) }
        }.start()
    }

    override fun onResume() {
        super.onResume(); Wearable.getDataClient(this).addListener(this); load()
        mergePutts(); startM5(ask = !m5Asked); m5Asked = true
    }
    override fun onPause() { super.onPause(); Wearable.getDataClient(this).removeListener(this); m5.stop() }
    override fun onDataChanged(events: DataEventBuffer) { events.release(); load() }

    /** Reads every data item the watch has put: /swings and /raw/<ts>. */
    private fun load() {
        Wearable.getDataClient(this).dataItems.addOnSuccessListener { buf ->
            raws.clear(); puttRaws.clear(); puttTraces.clear()
            for (item in buf) {
                val path = item.uri.path ?: continue
                val map = DataMapItem.fromDataItem(item).dataMap
                if (path == "/swings") {
                    swings = parseSwings(map.getString("swings") ?: "")
                    min = map.getDouble("min", 2.5); max = map.getDouble("max", 3.5); updated = map.getLong("updated")
                } else if (path == "/shots") {
                    shots = parseShots(map.getString("shots") ?: ""); shotsUpdated = map.getLong("updated")
                } else if (path == "/putts") {
                    watchPutts = parsePutts(map.getString("putts") ?: ""); puttUpdated = map.getLong("updated")
                } else if (path.startsWith("/putt_raw/")) {
                    puttRaws[map.getLong("ts")] = (map.getString("csv") ?: "") to map.getString("rejected")
                    Trace.parse(map.getString("trace"))?.let { puttTraces[map.getLong("ts")] = it }
                } else if (path.startsWith("/raw/")) {
                    val ts = map.getLong("ts")
                    parseRaw(ts, map.getString("rejected"), map.getString("csv") ?: "")?.let { raws[ts] = it }
                }
            }
            buf.release()
            mergePutts()
            if (sel !in swings.indices) sel = swings.lastIndex
            if (puttSel !in putts.indices) puttSel = putts.lastIndex
            avg = averageTrace(swings, raws)
            render()
        }.addOnFailureListener { status.text = "No se pudo leer el reloj. ¿Está emparejado con Galaxy Wearable?" }
    }

    /** Shows a given set of data (also used by tests and previews). */
    fun show(sw: List<Swing>, rw: Map<Long, Raw>, lo: Double, hi: Double, at: Long) {
        swings = sw; raws.clear(); raws.putAll(rw); min = lo; max = hi; updated = at
        sel = swings.lastIndex; avg = averageTrace(swings, raws); render()
    }

    /** Shows a given set of putts (tests and previews), on the Putt tab. */
    fun showPutts(list: List<Putt>, at: Long, traces: Map<Long, Trace> = emptyMap()) {
        setPutts(list); puttUpdated = at; puttSel = putts.lastIndex; mode = 1
        puttTraces.clear(); puttTraces.putAll(traces); replay = false; render()
    }

    /** Shows a given set of shots (tests and previews), on the Golpes tab. */
    fun showShots(list: List<Shot>, at: Long) { shots = list; shotsUpdated = at; mode = 2; render() }

    private fun render() {
        title.text = listOf("Tempo", "Putt", "Golpes")[mode]
        tabs.removeAllViews()
        listOf("Swing", "Putt", "Golpes").forEachIndexed { k, label ->
            tabs.addView(pill(label, filled = mode == k) { if (mode != k) { mode = k; render() } },
                LinearLayout.LayoutParams(0, -2, 1f).apply { if (k > 0) leftMargin = dp(8) })
        }
        when (mode) { 1 -> renderPutts(); 2 -> renderShots(); else -> renderSwings() }
    }

    private fun renderShots() {
        val fmt = SimpleDateFormat("d MMM · HH:mm", es)
        val measured = shots.filter { it.metres != null }
        status.text = if (shotsUpdated == 0L) "Todavía no llegaron golpes. Jugá con Distancias abierta en el reloj."
            else "${fmt.format(Date(shotsUpdated))} · ${measured.size} golpes medidos"
        body.removeAllViews()
        if (shots.isEmpty()) {
            body.addView(card().apply {
                addView(text("Cómo se usa", 15f, P.INK, bold))
                addView(text("En la cancha abrí Distancias en el reloj. Cada swing marca un golpe donde estás parada y mide el " +
                    "anterior, de bola a bola. En el reloj, mantené apretada la línea de golpe para elegir el palo de cada uno.",
                    13f, P.MUTED).apply { setPadding(0, dp(6), 0, 0) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
            return
        }
        val stats = clubStats(shots)
        body.addView(section("Cuánto hacés con cada palo"))
        body.addView(card().apply {
            if (stats.isEmpty()) addView(text("Todavía no hay golpes medidos con palo. Elegí el palo de cada golpe en el reloj " +
                "(Distancias › mantené la línea de golpe).", 13f, P.MUTED))
            else {
                addView(ClubChart(this@MainActivity).apply { this.stats = stats }, LinearLayout.LayoutParams(-1, -2))
                addView(legend(P.GREEN to "promedio", P.DEEP to "más corto – más largo"))
            }
            val noClub = measured.count { it.club.isEmpty() }
            if (noClub > 0) addView(text(if (noClub == 1) "1 golpe medido sin palo: elegilo en el reloj."
                else "$noClub golpes medidos sin palo: elegilos en el reloj.", 12f, P.AMBER, medium).apply { setPadding(0, dp(8), 0, 0) })
        }, LinearLayout.LayoutParams(-1, -2))
        body.addView(section("Vueltas"))
        val dayFmt = SimpleDateFormat("EEEE d 'de' MMMM", es)
        val byDay = shots.groupBy { SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(it.ts)) }.toSortedMap(reverseOrder())
        for ((_, day) in byDay) {
            body.addView(card().apply {
                addView(text(dayFmt.format(Date(day.first().ts)).replaceFirstChar { it.uppercase() }, 15f, P.INK, bold))
                val holes = day.map { it.hole }.distinct().size
                addView(text("$holes ${if (holes == 1) "hoyo" else "hoyos"} · ${day.size} golpes marcados", 12f, P.MUTED).apply { setPadding(0, 0, 0, dp(6)) })
                for ((hole, hs) in day.groupBy { it.hole }) {
                    addView(LinearLayout(this@MainActivity).apply {
                        setPadding(0, dp(5), 0, dp(5))
                        addView(text("$hole", 15f, P.DEEP, bold).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(30), -2))
                        addView(text(hs.sortedBy { it.n }.joinToString("  ·  ") { s ->
                            "${s.club.ifEmpty { "¿palo?" }} ${s.metres?.let { "$it m" } ?: "sin medir"}"
                        }, 13f, P.INK), LinearLayout.LayoutParams(0, -2, 1f))
                    })
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        body.addView(pill("Exportar CSV", filled = true) { export() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    }

    private fun renderPutts() {
        val fmt = SimpleDateFormat("d MMM · HH:mm", es)
        status.text = if (allPutts.isEmpty()) "Todavía no llegaron putts del reloj ni del M5."
            else "${fmt.format(Date(puttUpdated))} · ${putts.size} putts" + (allPutts.size - putts.size).let { if (it == 1) " · 1 descartado" else if (it > 1) " · $it descartados" else "" }
        body.removeAllViews()
        body.addView(m5Card(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        if (putts.isEmpty() && allPutts.isNotEmpty()) body.addView(restoreButton())
        if (putts.isEmpty()) {
            body.addView(card().apply {
                addView(text("Cómo se usa", 15f, P.INK, bold))
                addView(text("Con el M5: prendelo, dejá esta app abierta cerca y se conecta solo; los putts que guardó aparecen acá.\n" +
                    "Con el reloj: atalo al grip del putter, abrí Putt, tocá para empezar y quedate quieto en el " +
                    "address hasta que el arco se ponga verde. Cada putt aparece acá.", 13f, P.MUTED).apply { setPadding(0, dp(6), 0, 0) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
            return
        }
        val face = putts.map { it.faceDeg }.filter { !it.isNaN() }
        val nWrist = putts.count { it.wrist }
        val m = if (face.isEmpty()) 0.0 else face.average()
        val sd = if (face.size > 1) Math.sqrt(face.sumOf { (it - m) * (it - m) } / (face.size - 1)) else 0.0
        val within = if (face.isEmpty()) 0.0 else face.count { Math.abs(it) <= 1.0 } * 100.0 / face.size
        if (face.isEmpty()) body.addView(card(dark = true).apply {
            addView(text("Putt de muñeca", 13f, Color.argb(200, 255, 255, 255), medium))
            addView(text("$nWrist ${if (nWrist == 1) "putt" else "putts"}", 32f, Color.WHITE, bold))
            addView(chip("Tempo, backswing y velocidad · sin cara ni path", Color.argb(50, 255, 255, 255), Color.WHITE))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        else body.addView(row(
            card(dark = true).apply {
                addView(text("Cara media", 13f, Color.argb(200, 255, 255, 255), medium))
                addView(text(String.format(es, "%+.1f°", m), 40f, Color.WHITE, bold))
                addView(chip(String.format(es, "%s · dispersión ± %.1f°", faceLabel(m), sd), Color.argb(50, 255, 255, 255), Color.WHITE))
            } to 1.25f,
            card().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(Dial(this@MainActivity).apply {
                    lo = 0.0; hi = 100.0; value = within; progress = true; valueText = "${within.toInt()}%"
                    color = if (within >= 60) P.DEEP else P.AMBER
                }, LinearLayout.LayoutParams(-1, -2))
                addView(text("cara a ±1°", 12f, P.MUTED, medium).apply { gravity = Gravity.CENTER })
            } to 1f,
        ), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })

        if (face.isNotEmpty() && nWrist > 0) body.addView(text("La cara y el path son de los ${face.size} putts con el sensor en el grip; " +
            "los $nWrist de muñeca solo cuentan para tempo, velocidad y backswing.", 11f, Color.argb(220, 255, 255, 255)).apply { setPadding(dp(2), dp(8), 0, 0) })
        body.addView(section("Tu sesión"))
        fun med(f: (Putt) -> Double) = putts.map(f).sorted()[putts.size / 2]
        val tempo = med { it.tempo }; val speed = med { it.speed }; val back = med { it.backDeg }
        body.addView(row(
            dialCard("Tempo", String.format(es, "%.1f", tempo), ": 1", tempo, 1.0, 3.5, 1.8, 2.2, "Ref. 1,8–2,2", "Subida larga" to "Subida corta") to 1f,
            dialCard("Velocidad", String.format(es, "%.2f", speed), "m/s", speed, 0.0, 3.0, null, null, "cabeza, estimada") to 1f,
            dialCard("Backswing", String.format(es, "%.0f°", back), "grados", back, 0.0, 30.0, null, null, "largo del péndulo") to 1f,
        ))

        val paths = putts.map { it.pathDeg }.filter { !it.isNaN() }
        if (face.isNotEmpty()) body.addView(section("Path"))
        if (face.isEmpty()) { } else if (paths.isEmpty()) body.addView(card().apply {
            addView(text("Sin calibrar", 15f, P.INK, bold))
            addView(text("En el reloj: Ajustes › Putt: calibrar path, y hacé 5 putts rectos siguiendo la línea de la alfombra " +
                "con la cara cuadrada. Recalibrá cada vez que vuelvas a atar el reloj.", 13f, P.MUTED).apply { setPadding(0, dp(6), 0, 0) })
        }) else {
            val pm = paths.average()
            val psd = if (paths.size > 1) Math.sqrt(paths.sumOf { (it - pm) * (it - pm) } / (paths.size - 1)) else 0.0
            body.addView(card().apply {
                addView(LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(text("Path medio", 13f, P.MUTED, medium))
                        addView(text(String.format(es, "%+.1f°", pm), 30f, bandColor(pathBand(pm)), bold))
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(chip(String.format(es, "%s · ± %.1f°", pathLabel(pm), psd), Color.argb(24, 18, 33, 24), P.INK))
                })
                addView(FaceChart(this@MainActivity).apply {
                    path = true; putts = this@MainActivity.putts; selected = puttSel
                    onSelect = { puttSel = it; render() }
                }, LinearLayout.LayoutParams(-1, dp(190)))
                addView(text("Hacia dónde iba la cabeza en el impacto respecto a la línea calibrada. + fuera-dentro (hacia la izquierda), " +
                    "− dentro-fuera (hacia la derecha), para diestros.", 12f, P.MUTED).apply { setPadding(0, dp(6), 0, 0) })
            }, LinearLayout.LayoutParams(-1, -2))
        }

        if (face.isNotEmpty()) body.addView(section("Cara por putt"))
        if (face.isNotEmpty()) body.addView(card().apply {
            addView(FaceChart(this@MainActivity).apply {
                putts = this@MainActivity.putts; selected = puttSel
                onSelect = { puttSel = it; render() }
            }, LinearLayout.LayoutParams(-1, dp(210)))
            addView(legend(P.DEEP to "±1°", P.AMBER to "hasta 2,5°", P.RED to "más"))
            addView(text("Ángulo de la cara en el impacto respecto al address. Tocá una barra para ver ese putt.",
                12f, P.MUTED).apply { setPadding(0, dp(6), 0, 0) })
        })

        if (puttSel in putts.indices) body.addView(puttDetail(puttSel, fmt))

        body.addView(LinearLayout(this).apply {
            setPadding(0, dp(18), 0, 0)
            addView(pill("Exportar CSV", filled = true) { export() }, LinearLayout.LayoutParams(-1, -2))
        })
        if (allPutts.size > putts.size) body.addView(restoreButton())
        body.addView(text("Velocidad estimada: giro del péndulo × 1,1 m (hombros a cabeza del putter).", 11f, Color.argb(220, 255, 255, 255)).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0)
        })
    }

    /** Connection to the M5 putt sensor: state, battery, and what to do when it can't connect. */
    private fun m5Card() = card().apply {
        val st = m5.state
        val info = m5.info
        val (head, sub) = when {
            !packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_BLUETOOTH_LE) -> "M5: este celular no tiene Bluetooth LE" to ""
            !hasBlePerms() -> "M5: falta el permiso de Bluetooth" to "Tocá para darlo; sin eso la app no puede buscar el M5."
            m5.bluetoothOff -> "M5: el Bluetooth del celular está apagado" to "Prendelo y se conecta solo."
            st == M5Link.State.CONNECTED -> "M5 conectado" to listOfNotNull(
                info["bat"]?.let { "batería $it%" },
                if (info["path"] == "no") "path sin calibrar" else null,
                when (m5.lastSyncNew) { 0 -> "sin putts nuevos"; 1 -> "1 putt nuevo"; else -> "${m5.lastSyncNew} putts nuevos" }).joinToString(" · ")
            st == M5Link.State.SYNCING -> "M5: pasando los putts…" to ""
            st == M5Link.State.CONNECTING -> "M5: conectando…" to ""
            else -> "M5: buscando…" to "Prendé el M5 y dejalo cerca. Si no lo usás, ignorá esto."
        }
        addView(LinearLayout(this@MainActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(View(this@MainActivity).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL
                    setColor(when (st) { M5Link.State.CONNECTED -> P.DEEP; M5Link.State.OFF -> Color.GRAY; else -> P.AMBER }) }
            }, LinearLayout.LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(10) })
            addView(text(head, 14f, P.INK, bold), LinearLayout.LayoutParams(0, -2, 1f))
        })
        if (sub.isNotEmpty()) addView(text(sub, 12f, P.MUTED).apply { setPadding(dp(20), dp(2), 0, 0) })
        if (!hasBlePerms()) setOnClickListener { startM5(ask = true) }
    }

    private fun puttDetail(i: Int, fmt: SimpleDateFormat): View {
        val pt = putts[i]
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(22), 0, dp(8))
                addView(arrow("‹", i > 0) { puttSel = i - 1; render() })
                addView(text("Putt ${i + 1}", 20f, Color.WHITE, bold).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(arrow("›", i < putts.lastIndex) { puttSel = i + 1; render() })
            })
            addView(card().apply {
                addView(LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(if (pt.wrist) text(String.format(es, "%.1f : 1", pt.tempo), 30f, P.INK, bold)
                        else text(String.format(es, "%.1f°", Math.abs(pt.faceDeg)), 30f, bandColor(faceBand(pt.faceDeg)), bold), LinearLayout.LayoutParams(0, -2, 1f))
                    if (pt.ts > 0) addView(text((if (pt.fromM5) "M5 · " else "Reloj · ") + fmt.format(Date(pt.ts)), 12f, P.MUTED, medium))
                })
                if (pt.wrist) addView(chip("Tempo · reloj en la muñeca", Color.argb(24, 18, 33, 24), P.INK))
                else addView(chip("Cara " + faceLabel(pt.faceDeg).lowercase(es),
                    if (faceBand(pt.faceDeg) == Band.GOOD) Color.argb(30, 36, 160, 94) else Color.argb(28, 222, 78, 64),
                    if (faceBand(pt.faceDeg) == Band.GOOD) P.DEEP else P.RED))
            })
            if (!pt.wrist) addView(card().apply {
                val tr = puttTraces[pt.ts] ?: m5Traces[pt.ts]
                if (tr != null) {
                    addView(HeadTraceView(this@MainActivity).apply { face = pt.faceDeg; path = pt.pathDeg; trace = tr; if (!replay) showAll() }, LinearLayout.LayoutParams(-1, dp(190)))
                    addView(text("Recorrido de la cabeza como lo ves desde el address (el desvío lateral ×2). Tocá para repetirlo.", 11f, P.MUTED))
                } else addView(TopView(this@MainActivity).apply { face = pt.faceDeg; path = pt.pathDeg }, LinearLayout.LayoutParams(-1, dp(150)))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            addView(rowTop(
                puttTile("Path", if (pt.pathDeg.isNaN()) "—" else String.format(es, "%.1f", Math.abs(pt.pathDeg)), "°",
                    if (pt.wrist) "no se mide en la muñeca" else if (pt.pathDeg.isNaN()) "sin calibrar" else pathLabel(pt.pathDeg).lowercase(es)) to 1f,
                puttTile("Tempo", String.format(es, "%.1f", pt.tempo), ": 1", "${pt.backMs} / ${pt.downMs} ms") to 1f,
            ))
            addView(rowTop(
                puttTile("Velocidad", String.format(es, "%.2f", pt.speed), "m/s", "estimada") to 1f,
                puttTile("Backswing", String.format(es, "%.0f", pt.backDeg), "°", "del péndulo") to 1f,
            ))
            if (pt.ts != 0L) addView(LinearLayout(this@MainActivity).apply {
                setPadding(0, dp(10), 0, 0)
                addView(pill("Descartar este putt", filled = false) { askDiscard(i) }, LinearLayout.LayoutParams(-1, -2))
            })
        }
    }

    private fun restoreButton() = LinearLayout(this).apply {
        setPadding(0, dp(10), 0, 0)
        addView(pill("Recuperar descartados (${allPutts.size - putts.size})", filled = false) {
            discarded.removeAll(allPutts.map { it.ts }.toSet()); saveDiscarded(); setPutts(allPutts); render()
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun puttTile(title: String, value: String, unit: String, sub: String) = card().apply {
        setPadding(dp(12), dp(12), dp(12), dp(12))
        addView(text(title, 12f, P.MUTED, medium))
        addView(LinearLayout(this@MainActivity).apply {
            gravity = Gravity.BOTTOM
            addView(text(value, 24f, P.INK, bold)); addView(text(" $unit", 11f, P.MUTED).apply { setPadding(0, 0, 0, dp(4)) })
        })
        addView(text(sub, 11f, P.MUTED, medium))
    }

    private fun renderSwings() {
        val fmt = SimpleDateFormat("d MMM · HH:mm", es)
        val rejected = raws.values.count { it.rejected != null }
        status.text = if (updated == 0L) "Todavía no llegaron swings. Abrí Tempo en el reloj."
            else "${fmt.format(Date(updated))} · ${swings.size} swings" + if (rejected > 0) " · $rejected descartados" else ""
        body.removeAllViews()
        if (swings.isEmpty()) return

        // --- hero: average ratio + % in range ---
        val inRange = swings.count { band(it.ratio, min, max) != Band.OUT } * 100.0 / swings.size
        val med = swings.map { it.ratio }.sorted()[swings.size / 2]
        body.addView(row(
            card(dark = true).apply {
                addView(text("Proporción típica", 13f, Color.argb(200, 255, 255, 255), medium))
                addView(text(String.format(es, "%.1f : 1", med), 40f, Color.WHITE, bold))
                addView(chip(String.format(es, "Tu rango %.1f – %.1f", min, max), Color.argb(50, 255, 255, 255), Color.WHITE))
            } to 1.25f,
            card().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(Dial(this@MainActivity).apply {
                    lo = 0.0; hi = 100.0; value = inRange; progress = true; valueText = "${inRange.toInt()}%"
                    color = if (inRange >= 60) P.DEEP else P.AMBER
                }, LinearLayout.LayoutParams(-1, -2))
                addView(text("en rango", 12f, P.MUTED, medium).apply { gravity = Gravity.CENTER })
            } to 1f,
        ), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })

        // --- session dials against the reference for a 3:1 tempo ---
        body.addView(section("Tu sesión"))
        val back = swings.map { it.backMs }.sorted()[swings.size / 2] / 1000.0
        val down = swings.map { it.downMs }.sorted()[swings.size / 2] / 1000.0
        val speed = swings.map { it.peakDps }.sorted()[swings.size / 2].toDouble()
        body.addView(row(
            dialCard("Subida", String.format(es, "%.2f", back), "s", back, 0.5, 1.5, 0.75, 1.0, "Ref. 0,75–1,0 s") to 1f,
            dialCard("Bajada", String.format(es, "%.2f", down), "s", down, 0.15, 0.55, 0.25, 0.30, "Ref. 0,25–0,30 s") to 1f,
            dialCard("Velocidad", "${speed.toInt()}", "°/s", speed, 500.0, 2500.0, null, null, "máx. de giro") to 1f,
        ))

        // --- ratio of every swing ---
        body.addView(section("Proporción por swing"))
        body.addView(card().apply {
            addView(PillChart(this@MainActivity).apply {
                swings = this@MainActivity.swings; min = this@MainActivity.min; max = this@MainActivity.max; selected = sel
                onSelect = { sel = it; render() }
            }, LinearLayout.LayoutParams(-1, dp(210)))
            addView(legend(P.DEEP to "en rango", P.GREEN to "en el borde", P.RED to "fuera"))
            addView(text("Más alto: bajada rápida o subida larga. Más bajo: bajada lenta o subida apurada. Tocá una barra para ver ese swing.",
                12f, P.MUTED).apply { setPadding(0, dp(6), 0, 0) })
        })

        // --- one swing in detail ---
        if (sel in swings.indices) body.addView(detail(sel, fmt))

        body.addView(LinearLayout(this).apply {
            setPadding(0, dp(18), 0, 0)
            addView(pill("Exportar CSV", filled = true) { export() }, LinearLayout.LayoutParams(-1, -2))
        })
        body.addView(text("Velocidad: giro máximo del antebrazo en °/s, no la velocidad del palo.", 11f, Color.argb(220, 255, 255, 255)).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0)
        })
    }

    private fun detail(i: Int, fmt: SimpleDateFormat): View {
        val s = swings[i]
        val b = band(s.ratio, min, max)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(22), 0, dp(8))
                addView(arrow("‹", i > 0) { sel = i - 1; render() })
                addView(text("Swing ${i + 1}", 20f, Color.WHITE, bold).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(arrow("›", i < swings.lastIndex) { sel = i + 1; render() })
            })
            addView(card().apply {
                addView(LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(text(String.format(es, "%.2f : 1", s.ratio), 30f, bandColor(b), bold), LinearLayout.LayoutParams(0, -2, 1f))
                    if (s.ts > 0) addView(text(fmt.format(Date(s.ts)), 12f, P.MUTED, medium))
                })
                val why = cause(s, swings.take(i), min, max)
                addView(chip(why ?: if (b == Band.GOOD) "Buen ritmo" else "Cerca del límite",
                    if (why != null) Color.argb(28, 222, 78, 64) else Color.argb(30, 36, 160, 94),
                    if (why != null) P.RED else P.DEEP))
                addView(TraceView(this@MainActivity).apply { swing = s; raw = raws[s.ts]; this.avg = this@MainActivity.avg },
                    LinearLayout.LayoutParams(-1, dp(200)).apply { topMargin = dp(12) })
                addView(legend(Color.rgb(16, 104, 96) to "este swing", P.MUTED to "tu promedio (- -)", P.BLUE to "subida", P.VIOLET to "bajada"))
            })
            val earlier = swings.take(i).takeLast(20).ifEmpty { swings }
            fun med(f: (Swing) -> Int) = earlier.map(f).sorted()[earlier.size / 2]
            addView(rowTop(
                tile("Subida", "${s.backMs}", "ms", s.backMs - med { it.backMs }) to 1f,
                tile("Bajada", "${s.downMs}", "ms", s.downMs - med { it.downMs }) to 1f,
                tile("Velocidad", "${s.peakDps}", "°/s", s.peakDps - med { it.peakDps }, higherIsNeutral = true) to 1f,
            ))
            addView(text((if (s.topClear) "Top claro" else "Top dudoso") + " · impacto por " + (if (s.impactByAccel) "golpe" else "giro"),
                11f, Color.argb(220, 255, 255, 255)).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) })
        }
    }

    // --- building blocks ---
    private fun text(t: String, size: Float, color: Int, face: Typeface? = null) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color); face?.let { typeface = it }
    }
    private fun section(t: String) = text(t, 17f, Color.WHITE, bold).apply { setPadding(dp(2), dp(22), 0, dp(8)) }
    private fun card(dark: Boolean = false) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14))
        // frosted glass: mostly white (or navy), with a fading light edge instead of a solid border
        background = GlassDrawable(if (dark) Color.argb(185, 5, 25, 55) else Color.argb(200, 255, 255, 255), 24 * d, 1.4f * d, dark)
    }
    private fun row(vararg items: Pair<View, Float>) = LinearLayout(this).apply {
        items.forEachIndexed { k, (v, w) ->
            addView(v, LinearLayout.LayoutParams(0, -1, w).apply { if (k > 0) leftMargin = dp(10) })
        }
    }
    private fun rowTop(vararg items: Pair<View, Float>) = row(*items).apply {
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
    }
    private fun chip(t: String, bg: Int, fg: Int) = text(t, 12f, fg, medium).apply {
        setPadding(dp(10), dp(5), dp(10), dp(5))
        background = GradientDrawable().apply { setColor(bg); cornerRadius = 50 * d }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) }
    }
    private fun pill(t: String, filled: Boolean, f: () -> Unit) = text(t, 14f, Color.WHITE, bold).apply {
        gravity = Gravity.CENTER; setPadding(dp(18), dp(11), dp(18), dp(11))
        background = GradientDrawable().apply {
            cornerRadius = 50 * d
            if (filled) { setColor(Color.argb(200, 5, 25, 55)); setStroke(dp(1), Color.argb(70, 255, 255, 255)) }
            else { setColor(Color.argb(60, 255, 255, 255)); setStroke(dp(1), Color.argb(170, 255, 255, 255)) }
        }
        setOnClickListener { f() }
    }
    private fun arrow(t: String, on: Boolean, f: () -> Unit) = text(t, 26f, if (on) Color.WHITE else Color.argb(70, 255, 255, 255), bold).apply {
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            setColor(if (on) Color.argb(60, 255, 255, 255) else Color.TRANSPARENT); cornerRadius = 50 * d
            if (on) setStroke(dp(1), Color.argb(150, 255, 255, 255))
        }
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        if (on) setOnClickListener { f() }
    }
    private fun legend(vararg items: Pair<Int, String>) = LinearLayout(this).apply {
        setPadding(0, dp(8), 0, 0); gravity = Gravity.CENTER_HORIZONTAL
        for ((c, label) in items) {
            addView(View(this@MainActivity).apply { background = GradientDrawable().apply { setColor(c); cornerRadius = 50 * d } },
                LinearLayout.LayoutParams(dp(8), dp(8)).apply { gravity = Gravity.CENTER_VERTICAL; rightMargin = dp(5) })
            addView(text(label, 11f, P.MUTED), LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(12) })
        }
    }
    private fun dialCard(title: String, shown: String, unit: String, v: Double, lo: Double, hi: Double,
                         refLo: Double?, refHi: Double?, ref: String, labels: Pair<String, String> = "Lenta" to "Rápida"): View {
        val state = when {
            refLo == null || refHi == null -> null
            v > refHi -> labels.first to P.AMBER
            v < refLo -> labels.second to P.AMBER
            else -> "Bien" to P.GREEN
        }
        return card().apply {
            setPadding(dp(10), dp(12), dp(10), dp(12)); gravity = Gravity.CENTER_HORIZONTAL
            addView(text(title, 13f, P.INK, bold).apply { gravity = Gravity.CENTER })
            addView(Dial(this@MainActivity).apply {
                this.lo = lo; this.hi = hi; this.refLo = refLo; this.refHi = refHi; value = v; valueText = shown
                color = state?.second ?: P.DEEP
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            addView(text(unit, 11f, P.MUTED).apply { gravity = Gravity.CENTER })
            addView(text(state?.first ?: "tu media", 14f, state?.second ?: P.INK, bold).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0) })
            addView(text(ref, 10.5f, P.MUTED).apply { gravity = Gravity.CENTER })
        }
    }
    /** A number of this swing with its difference from the player's usual one. */
    private fun tile(title: String, value: String, unit: String, delta: Int, higherIsNeutral: Boolean = false) = card().apply {
        setPadding(dp(12), dp(12), dp(12), dp(12))
        addView(text(title, 12f, P.MUTED, medium))
        addView(LinearLayout(this@MainActivity).apply {
            gravity = Gravity.BOTTOM
            addView(text(value, 24f, P.INK, bold)); addView(text(" $unit", 11f, P.MUTED).apply { setPadding(0, 0, 0, dp(4)) })
        })
        val sign = if (delta >= 0) "+" else "−"
        val big = Math.abs(delta) > if (unit == "ms") 60 else 150
        addView(text("$sign${Math.abs(delta)} vs tu habitual", 11f, if (big && !higherIsNeutral) P.AMBER else P.MUTED, medium))
    }

    /** Two CSV files, shared to any app (mail, WhatsApp, Drive…). */
    private fun export() {
        val dir = File(cacheDir, "export").apply { mkdirs() }
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val a = File(dir, "swings.csv").apply {
            writeText("n,fecha,proporcion,subida_ms,bajada_ms,velocidad_dps,top,impacto\n" + swings.withIndex().joinToString("\n") { (i, s) ->
                "${i + 1},${if (s.ts > 0) fmt.format(Date(s.ts)) else ""},${String.format(Locale.US, "%.2f", s.ratio)},${s.backMs},${s.downMs},${s.peakDps},${if (s.topClear) "claro" else "dudoso"},${if (s.impactByAccel) "golpe" else "giro"}"
            })
        }
        val b = File(dir, "datos_crudos.csv").apply {
            writeText("ts,descartado,t_ms,gx,gy,gz\n" + raws.values.sortedBy { it.ts }.joinToString("") { r ->
                r.csv.lines().drop(1).filter { it.isNotBlank() }.joinToString("") { "${r.ts},${r.rejected ?: ""},$it\n" }
            })
        }
        val files = arrayListOf(a, b)
        if (allPutts.isNotEmpty()) {
            files.add(File(dir, "putts.csv").apply {
                writeText("n,fecha,cara_deg,cara,path_deg,tempo,subida_ms,bajada_ms,velocidad_ms,backswing_deg,descartado\n" + allPutts.withIndex().joinToString("\n") { (i, p) ->
                    "${i + 1},${if (p.ts > 0) fmt.format(Date(p.ts)) else ""},${if (p.wrist) "" else String.format(Locale.US, "%.2f", p.faceDeg)},${if (p.wrist) "muneca" else faceLabel(p.faceDeg).lowercase(Locale.US)}," +
                        "${if (p.pathDeg.isNaN()) "" else String.format(Locale.US, "%.2f", p.pathDeg)},"  +
                        "${String.format(Locale.US, "%.2f", p.tempo)},${p.backMs},${p.downMs},${String.format(Locale.US, "%.3f", p.speed)},${String.format(Locale.US, "%.1f", p.backDeg)}," +
                        if (p.ts != 0L && p.ts in discarded) "si" else ""
                })
            })
            files.add(File(dir, "putts_crudos.csv").apply {
                writeText("ts,descartado,t_s,ax,ay,az,gx,gy,gz\n" + puttRaws.toSortedMap().entries.joinToString("") { (ts, v) ->
                    v.first.lines().drop(1).filter { it.isNotBlank() }.joinToString("") { "$ts,${v.second ?: ""},$it\n" }
                })
            })
        }
        if (shots.isNotEmpty()) {
            files.add(File(dir, "golpes.csv").apply {
                writeText("fecha,hoyo,golpe,palo,metros,lat_desde,lon_desde,lat_hasta,lon_hasta,marcado\n" + shots.joinToString("\n") { s ->
                    "${fmt.format(Date(s.ts))},${s.hole},${s.n},${s.club},${s.metres ?: ""},${s.fromLat},${s.fromLon},${s.toLat ?: ""},${s.toLon ?: ""},${if (s.auto) "swing" else "a mano"}"
                })
            })
        }
        val uris = files.map { FileProvider.getUriForFile(this, "golf.tempo.swing.export", it) }
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "text/csv"; putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris)); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Exportar datos"))
    }
}

/** Average rotation speed of the accepted swings, aligned at impact, every 10 ms from -2000 to +600 ms. */
fun averageTrace(swings: List<Swing>, raws: Map<Long, Raw>): DoubleArray? {
    val used = swings.mapNotNull { s -> raws[s.ts]?.takeIf { it.rejected == null && it.t.size > 10 } }
    if (used.size < 3) return null
    val n = 261
    val sum = DoubleArray(n); val cnt = IntArray(n)
    for (r in used) {
        val tImp = r.t[r.mag.indices.maxBy { r.mag[it] }]
        var j = 0
        for (k in 0 until n) {
            val t = tImp - 2000 + k * 10
            while (j < r.t.size - 2 && r.t[j + 1] < t) j++
            if (t < r.t.first() || t > r.t.last()) continue
            val f = ((t - r.t[j]) / (r.t[j + 1] - r.t[j])).coerceIn(0.0, 1.0)
            sum[k] += r.mag[j] + (r.mag[j + 1] - r.mag[j]) * f; cnt[k]++
        }
    }
    return DoubleArray(n) { if (cnt[it] >= 3) sum[it] / cnt[it] else Double.NaN }
}
