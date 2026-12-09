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

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Number) = (v.toFloat() * d).toInt()
    private val bold = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(18, 60, 48)
        window.navigationBarColor = Color.rgb(30, 56, 66)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(18), dp(16), dp(32)) }
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(text("Tempo", 32f, Color.WHITE, bold))
                status = text("Buscando datos del reloj…", 13f, Color.argb(210, 255, 255, 255))
                addView(status)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(pill("Actualizar", filled = false) { load() })
        })
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(body)
        bg = android.widget.ImageView(this).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; setBackgroundColor(Color.rgb(40, 70, 60)) }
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

    override fun onResume() { super.onResume(); Wearable.getDataClient(this).addListener(this); load() }
    override fun onPause() { super.onPause(); Wearable.getDataClient(this).removeListener(this) }
    override fun onDataChanged(events: DataEventBuffer) { events.release(); load() }

    /** Reads every data item the watch has put: /swings and /raw/<ts>. */
    private fun load() {
        Wearable.getDataClient(this).dataItems.addOnSuccessListener { buf ->
            raws.clear()
            for (item in buf) {
                val path = item.uri.path ?: continue
                val map = DataMapItem.fromDataItem(item).dataMap
                if (path == "/swings") {
                    swings = parseSwings(map.getString("swings") ?: "")
                    min = map.getDouble("min", 2.5); max = map.getDouble("max", 3.5); updated = map.getLong("updated")
                } else if (path.startsWith("/raw/")) {
                    val ts = map.getLong("ts")
                    parseRaw(ts, map.getString("rejected"), map.getString("csv") ?: "")?.let { raws[ts] = it }
                }
            }
            buf.release()
            if (sel !in swings.indices) sel = swings.lastIndex
            avg = averageTrace(swings, raws)
            render()
        }.addOnFailureListener { status.text = "No se pudo leer el reloj. ¿Está emparejado con Galaxy Wearable?" }
    }

    /** Shows a given set of data (also used by tests and previews). */
    fun show(sw: List<Swing>, rw: Map<Long, Raw>, lo: Double, hi: Double, at: Long) {
        swings = sw; raws.clear(); raws.putAll(rw); min = lo; max = hi; updated = at
        sel = swings.lastIndex; avg = averageTrace(swings, raws); render()
    }

    private fun render() {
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
        // frosted glass: translucent white (or deep green) with a fine light border
        background = GradientDrawable().apply {
            setColor(if (dark) Color.argb(185, 10, 60, 38) else Color.argb(196, 255, 255, 255)); cornerRadius = 24 * d
            setStroke(dp(1), Color.argb(if (dark) 70 else 170, 255, 255, 255))
        }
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
            if (filled) { setColor(Color.argb(225, 10, 60, 38)); setStroke(dp(1), Color.argb(70, 255, 255, 255)) }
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
                         refLo: Double?, refHi: Double?, ref: String): View {
        val state = when {
            refLo == null || refHi == null -> null
            v > refHi -> "Lenta" to P.AMBER
            v < refLo -> "Rápida" to P.AMBER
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
        val uris = arrayListOf(a, b).map { FileProvider.getUriForFile(this, "golf.tempo.swing.export", it) }
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "text/csv"; putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris)); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Exportar swings"))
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
