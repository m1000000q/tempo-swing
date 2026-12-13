package golf.tempo

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * The shots measured in Distancias: today's round hole by hole, and the average distance per club
 * over every measured shot. Tap a shot to choose its club, hold it to delete it.
 */
class ShotsActivity : Activity() {
    private val green = Color.rgb(47, 191, 107)
    private val grey = Color.rgb(160, 175, 165)
    private val flag = Color.rgb(255, 210, 63)
    private lateinit var settings: Settings
    private lateinit var shots: MutableList<Shot>
    private lateinit var list: LinearLayout
    private var d = 1f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = Settings(this)
        settings.saveShots(settings.shots(), this)
        d = resources.displayMetrics.density
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val pad = (resources.displayMetrics.widthPixels * 0.14).toInt()
            setPadding(pad, pad, pad, pad)
        }
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.BLACK); addView(list) })
        showRound()
    }

    private fun text(s: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); gravity = Gravity.CENTER
        if (bold) typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }

    private fun pill(s: String, bg: Int, onClick: () -> Unit, onLong: (() -> Unit)? = null) = text(s, 14f).apply {
        background = GradientDrawable().apply { setColor(bg); cornerRadius = 18 * d }
        setPadding((10 * d).toInt(), (7 * d).toInt(), (10 * d).toInt(), (7 * d).toInt())
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = (6 * d).toInt() }
        setOnClickListener { onClick() }
        onLong?.let { f -> setOnLongClickListener { f(); true } }
    }

    private fun showRound() {
        shots = settings.shots()
        list.removeAllViews()
        list.addView(text("Golpes", 18f, bold = true))
        val today = System.currentTimeMillis() / ShotTracker.DAY
        val round = shots.filter { it.ts / ShotTracker.DAY == today }
        if (round.isEmpty()) list.addView(text("Hoy no hay golpes.\nEn Distancias se marcan solos con cada swing, o tocando la línea de golpe.", 12f, grey))
        for ((hole, hs) in round.groupBy { it.hole }) {
            list.addView(text("Hoyo $hole", 13f, flag, true).apply { setPadding(0, (8 * d).toInt(), 0, 0) })
            for (s in hs) {
                val m = s.metres?.let { "$it m" } ?: "sin medir"
                list.addView(pill("${s.n}. ${s.club.ifEmpty { "¿palo?" }} · $m" + if (!s.auto) " ✋" else "", Color.rgb(28, 40, 32),
                    onClick = { pickClub(s) }, onLong = { delete(s) }))
            }
        }
        val avg = clubAverages(shots)
        if (avg.isNotEmpty()) {
            list.addView(text("Promedio por palo", 13f, green, true).apply { setPadding(0, (12 * d).toInt(), 0, 0) })
            list.addView(text(avg.joinToString("\n") { (c, m, n) -> "$c  $m m  ($n)" }, 13f))
        }
        list.addView(text("Tocá un golpe: palo · mantené: borrar", 11f, grey).apply { setPadding(0, (10 * d).toInt(), 0, 0) })
        if (shots.isNotEmpty()) list.addView(pill("Borrar todo (mantené)", Color.rgb(70, 30, 30), onClick = {
            Toast.makeText(this, "Mantené apretado para borrar", Toast.LENGTH_SHORT).show()
        }, onLong = { settings.saveShots(emptyList(), this); showRound() }))
    }

    private fun pickClub(s: Shot) {
        list.removeAllViews()
        list.addView(text("Golpe ${s.n} · hoyo ${s.hole}", 15f, bold = true))
        for (c in CLUBS + "Sin palo") {
            pill(c, if (c == s.club) Color.rgb(10, 107, 52) else Color.rgb(28, 40, 32), onClick = {
                val i = shots.indexOfFirst { it.ts == s.ts && it.hole == s.hole }
                if (i >= 0) { shots[i] = s.copy(club = if (c == "Sin palo") "" else c); settings.saveShots(shots, this) }
                showRound()
            }).also { list.addView(it) }
        }
    }

    private fun delete(s: Shot) {
        val i = shots.indexOfFirst { it.ts == s.ts && it.hole == s.hole }
        if (i < 0) return
        shots.removeAt(i)
        // A false shot (e.g. a swing away from the ball): the shot before it now ends where the next one starts.
        val prev = (i - 1).takeIf { it >= 0 && shots[it].hole == s.hole && shots[it].to == s.from }
        if (prev != null) shots[prev] = shots[prev].copy(to = shots.getOrNull(i)?.takeIf { it.hole == s.hole }?.from)
        // Renumber that hole's shots of the same day.
        var n = 0
        for (j in shots.indices) {
            val x = shots[j]
            if (x.hole == s.hole && x.ts / ShotTracker.DAY == s.ts / ShotTracker.DAY) shots[j] = x.copy(n = ++n)
        }
        settings.saveShots(shots, this)
        showRound()
    }

    override fun onBackPressed() {
        if (list.childCount > 0 && (list.getChildAt(0) as? TextView)?.text?.startsWith("Golpe ") == true) showRound()
        else @Suppress("DEPRECATION") super.onBackPressed()
    }
}
