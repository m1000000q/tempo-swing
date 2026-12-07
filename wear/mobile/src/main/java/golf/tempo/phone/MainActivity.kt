package golf.tempo.phone

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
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
 * Reads what the watch app syncs (swings and raw sensor data) and shows the session:
 * summary, ratio chart over the player's range, every swing, and its sensor trace on tap.
 */
class MainActivity : Activity(), DataClient.OnDataChangedListener {
    private val es = Locale("es", "ES")
    private val bg = Color.rgb(12, 20, 15)
    private val card = Color.rgb(24, 36, 28)
    private lateinit var status: TextView
    private lateinit var stats: GridLayout
    private lateinit var chart: RatioChart
    private lateinit var list: LinearLayout
    private var swings: List<Swing> = emptyList()
    private val raws = HashMap<Long, Raw>()
    private var min = 2.5
    private var max = 3.5
    private var updated = 0L
    private var open: Long? = null

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(20), dp(16), dp(32)) }
        col.addView(text("Golf · Tempo", 30f, Color.WHITE, bold = true))
        status = text("Buscando datos del reloj…", 14f, MUTED).also { it.gravity = Gravity.START }
        col.addView(status)
        stats = GridLayout(this).apply { columnCount = 2; setPadding(0, dp(14), 0, dp(6)) }
        col.addView(stats)
        col.addView(section("Proporción de cada swing"))
        chart = RatioChart(this).apply { layoutParams = LinearLayout.LayoutParams(-1, dp(210)) }
        col.addView(panel(chart))
        col.addView(text("Cada punto es un swing. La altura es la proporción subida ÷ bajada: 3:1 = la subida dura 3 veces lo que la bajada. " +
            "Arriba de la franja verde, la bajada fue muy rápida comparada con la subida (o la subida muy larga, con pausa arriba). " +
            "Abajo, la bajada fue lenta comparada con la subida (o la subida apurada). " +
            "Verde: en tu rango · amarillo: en el borde · rojo: fuera.", 12f, MUTED).apply { setPadding(dp(4), dp(8), dp(4), 0) })
        col.addView(LinearLayout(this).apply {
            setPadding(0, dp(12), 0, 0)
            addView(button("Exportar CSV") { export() }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
            addView(button("Actualizar") { load() }, LinearLayout.LayoutParams(0, -2, 1f))
        })
        col.addView(section("Swings · tocá uno para ver la curva"))
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)
        setContentView(ScrollView(this).apply { setBackgroundColor(bg); addView(col) })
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
            render()
        }.addOnFailureListener { status.text = "No se pudo leer el reloj. ¿Está emparejado con Galaxy Wearable?" }
    }

    private fun render() {
        val fmt = SimpleDateFormat("d MMM HH:mm", es)
        val rejected = raws.values.count { it.rejected != null }
        status.text = if (updated == 0L) "Todavía no llegaron swings. Abrí Tempo o Historial en el reloj."
            else "Sincronizado ${fmt.format(Date(updated))} · ${swings.size} swings" + if (rejected > 0) " · $rejected descartados" else ""
        stats.removeAllViews()
        if (swings.isNotEmpty()) {
            val inRange = swings.count { band(it.ratio, min, max) != Band.OUT } * 100 / swings.size
            stat(String.format(es, "%.1f : 1", swings.map { it.ratio }.average()), "Proporción media")
            stat("$inRange %", String.format(es, "En rango %.1f–%.1f", min, max))
            stat("${swings.map { it.backMs }.average().toInt()} / ${swings.map { it.downMs }.average().toInt()}", "Subida / bajada media (ms)")
            stat("${swings.map { it.peakDps }.average().toInt()}°/s", "Velocidad de bajada media")
            // Each half against the usual reference for a 3:1 tempo (backswing ~0.75–1.0 s, downswing ~0.25–0.30 s).
            val back = swings.map { it.backMs }.sorted()[swings.size / 2]; val down = swings.map { it.downMs }.sorted()[swings.size / 2]
            stat(String.format(es, "%.2f s", back / 1000.0), when { back > 1000 -> "Subida: más lenta que la referencia (0,75–1,0 s)"; back < 750 -> "Subida: más rápida que la referencia (0,75–1,0 s)"; else -> "Subida: dentro de la referencia (0,75–1,0 s)" })
            stat(String.format(es, "%.2f s", down / 1000.0), when { down > 300 -> "Bajada: más lenta que la referencia (0,25–0,30 s)"; down < 250 -> "Bajada: más rápida que la referencia (0,25–0,30 s)"; else -> "Bajada: dentro de la referencia (0,25–0,30 s)" })
        }
        chart.min = min; chart.max = max; chart.swings = swings
        list.removeAllViews()
        swings.withIndex().reversed().forEach { (i, s) -> list.addView(row(i + 1, s, fmt)) }
    }

    private fun row(n: Int, s: Swing, fmt: SimpleDateFormat): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply { setColor(card); cornerRadius = 14 * d }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(text(String.format(es, "%.1f:1", s.ratio), 22f, bandColor(band(s.ratio, min, max)), bold = true).apply { gravity = Gravity.START; setPadding(0, 0, dp(12), 0) })
        head.addView(text("${s.backMs} / ${s.downMs} ms · ${s.peakDps}°/s", 15f, Color.WHITE).apply { gravity = Gravity.START })
        box.addView(head)
        cause(s, swings.take(n - 1), min, max)?.let { box.addView(text(it, 14f, bandColor(Band.OUT), bold = true).apply { gravity = Gravity.START }) }
        val when_ = if (s.ts > 0) fmt.format(Date(s.ts)) + " · " else ""
        box.addView(text("#$n · $when_" + (if (s.topClear) "top claro" else "top dudoso") + " · impacto por " + (if (s.impactByAccel) "golpe" else "giro"), 12f, MUTED).apply { gravity = Gravity.START })
        val raw = raws[s.ts]
        if (open == s.ts && s.ts > 0) {
            if (raw == null) box.addView(text("Sin datos crudos (el reloj guarda los últimos 30)", 12f, MUTED).apply { gravity = Gravity.START })
            else {
                box.addView(TraceView(this).apply { this.swing = s; this.raw = raw; layoutParams = LinearLayout.LayoutParams(-1, dp(170)).apply { topMargin = dp(8) } })
                box.addView(text("", 12f, MUTED).apply {
                    gravity = Gravity.START
                    text = android.text.SpannableStringBuilder().apply {
                        fun dot(c: Int) { val a = length; append("■ "); setSpan(android.text.style.ForegroundColorSpan(c), a, a + 1, 0) }
                        dot(Color.rgb(70, 150, 230)); append("subida   "); dot(Color.rgb(170, 110, 230)); append("bajada   · línea: velocidad de giro de la muñeca")
                    }
                })
            }
        }
        box.setOnClickListener { open = if (open == s.ts) null else s.ts; render() }
        return box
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

    // --- small view helpers ---
    private fun text(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
    private fun section(t: String) = text(t, 16f, Color.WHITE, bold = true).apply { setPadding(0, dp(18), 0, dp(6)) }
    private fun panel(v: View) = LinearLayout(this).apply {
        setPadding(dp(8), dp(8), dp(8), dp(8)); background = GradientDrawable().apply { setColor(card); cornerRadius = 14 * d }; addView(v)
    }
    private fun button(t: String, f: () -> Unit) = text(t, 15f, Color.WHITE, bold = true).apply {
        gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(12))
        background = GradientDrawable().apply { setColor(Color.rgb(10, 107, 52)); cornerRadius = 22 * d }
        setOnClickListener { f() }
    }
    private fun stat(value: String, label: String) {
        stats.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), dp(10), dp(6))
            addView(text(value, 24f, Color.WHITE, bold = true)); addView(text(label, 12f, MUTED))
            layoutParams = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply { width = 0 }
        })
    }
}
