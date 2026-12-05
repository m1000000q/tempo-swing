package golf.tempo

import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class LatLon(val lat: Double, val lon: Double)

/** Local flat projection in metres around an origin: accurate to <0.1% over a golf course. */
class Proj(o: LatLon) {
    private val lat0 = o.lat; private val lon0 = o.lon
    private val kx = 111_320.0 * cos(o.lat * PI / 180); private val ky = 110_540.0
    fun xy(p: LatLon) = doubleArrayOf((p.lon - lon0) * kx, (p.lat - lat0) * ky)
}

fun dist(a: LatLon, b: LatLon): Double { val p = Proj(a).xy(b); return hypot(p[0], p[1]) }

class Area(val kind: String, val poly: List<LatLon>) {
    val centre: LatLon = LatLon(poly.map { it.lat }.average(), poly.map { it.lon }.average())
}

class Hole(val ref: Int, val par: Int?, val line: List<LatLon>) {
    val tee get() = line.first()
    val pin get() = line.last()
    var green: Area? = null
    val hazards = ArrayList<Area>()
    /** Hole made from a green the player assigned (no fairway line in the map). */
    var assignedByPlayer = false
}

class Course(val holes: List<Hole>, val greens: List<Area> = emptyList()) {
    fun hole(ref: Int) = holes.firstOrNull { it.ref == ref }
    /** With several courses stored, the hole with that number closest to the player. */
    fun hole(ref: Int, near: LatLon) = holes.filter { it.ref == ref }.minByOrNull { dist(near, it.pin) }
    fun nearestHole(p: LatLon) = holes.minByOrNull { h -> h.line.zipWithNext().minOf { (a, b) -> segDist(p, a, b) } }
}

data class Hazard(val label: String, val front: Int, val back: Int)
data class Yardage(val front: Int?, val centre: Int, val back: Int?, val hazards: List<Hazard>)

/** Distance from p to segment a-b in metres. */
fun segDist(p: LatLon, a: LatLon, b: LatLon): Double {
    val pr = Proj(p); val (ax, ay) = pr.xy(a).let { it[0] to it[1] }; val (bx, by) = pr.xy(b).let { it[0] to it[1] }
    val dx = bx - ax; val dy = by - ay; val l2 = dx * dx + dy * dy
    val t = if (l2 == 0.0) 0.0 else ((-ax) * dx + (-ay) * dy) / l2
    val tc = t.coerceIn(0.0, 1.0)
    return hypot(ax + tc * dx, ay + tc * dy)
}

/** How far along the hole line (from tee) the point p projects, in metres. */
fun alongHole(h: Hole, p: LatLon): Double {
    var best = Double.MAX_VALUE; var bestAlong = 0.0; var acc = 0.0
    for ((a, b) in h.line.zipWithNext()) {
        val pr = Proj(a); val bb = pr.xy(b); val pp = pr.xy(p)
        val l = hypot(bb[0], bb[1]); val t = if (l == 0.0) 0.0 else ((pp[0] * bb[0] + pp[1] * bb[1]) / (l * l)).coerceIn(0.0, 1.0)
        val d = hypot(pp[0] - t * bb[0], pp[1] - t * bb[1])
        if (d < best) { best = d; bestAlong = acc + t * l }
        acc += l
    }
    return bestAlong
}

/** Front/back of the green along the line from the player through the green centre. */
fun greenFrontBack(p: LatLon, g: Area): Pair<Int, Int>? {
    val pr = Proj(p); val c = pr.xy(g.centre); val cl = hypot(c[0], c[1]); if (cl < 1) return null
    val ux = c[0] / cl; val uy = c[1] / cl
    val ts = ArrayList<Double>()
    val pts = g.poly.map { pr.xy(it) }
    for (i in pts.indices) {
        val a = pts[i]; val b = pts[(i + 1) % pts.size]
        val ex = b[0] - a[0]; val ey = b[1] - a[1]
        val den = ux * ey - uy * ex; if (kotlin.math.abs(den) < 1e-9) continue
        val t = (a[0] * ey - a[1] * ex) / den      // distance along ray
        val s = (a[0] * uy - a[1] * ux) / den      // position along edge
        if (s in 0.0..1.0 && t > 0) ts.add(t)
    }
    if (ts.size < 2) return null
    return ts.min().toInt() to ts.max().toInt()
}

fun yardage(h: Hole, p: LatLon): Yardage {
    val g = h.green
    val centre = dist(p, g?.centre ?: h.pin).toInt()
    val fb = g?.let { greenFrontBack(p, it) }
    val me = alongHole(h, p)
    val hz = h.hazards.mapNotNull { a ->
        val ahead = a.poly.filter { alongHole(h, it) > me + 5 }
        if (ahead.isEmpty()) return@mapNotNull null
        val ds = ahead.map { dist(p, it) }
        val f = ds.min().toInt(); val b = ds.max().toInt()
        if (f >= centre) null else Hazard(if (a.kind == "bunker") "Bunker" else "Agua", f, b)
    }.sortedBy { it.front }.take(3)
    return Yardage(fb?.first, centre, fb?.second, hz)
}

private fun inside(p: LatLon, poly: List<LatLon>): Boolean {
    var c = false; var j = poly.size - 1
    for (i in poly.indices) {
        val a = poly[i]; val b = poly[j]
        if ((a.lat > p.lat) != (b.lat > p.lat) && p.lon < (b.lon - a.lon) * (p.lat - a.lat) / (b.lat - a.lat) + a.lon) c = !c
        j = i
    }
    return c
}

/** Builds a course from an Overpass `out geom` JSON answer. */
fun parseCourse(json: String): Course {
    val els = JSONObject(json).getJSONArray("elements")
    val holes = ArrayList<Hole>(); val greens = ArrayList<Area>(); val hazards = ArrayList<Area>()
    for (i in 0 until els.length()) {
        val e = els.getJSONObject(i)
        val geom = e.optJSONArray("geometry") ?: continue
        val pts = (0 until geom.length()).map { geom.getJSONObject(it).let { g -> LatLon(g.getDouble("lat"), g.getDouble("lon")) } }
        if (pts.size < 2) continue
        val tags = e.optJSONObject("tags") ?: JSONObject()
        val golf = tags.optString("golf"); val natural = tags.optString("natural")
        when {
            golf == "hole" -> tags.optString("ref").toIntOrNull()?.let { holes.add(Hole(it, tags.optString("par").toIntOrNull(), pts)) }
            golf == "green" -> greens.add(Area("green", pts))
            golf == "bunker" -> hazards.add(Area("bunker", pts))
            golf == "water_hazard" || golf == "lateral_water_hazard" || natural == "water" -> hazards.add(Area("water", pts))
        }
    }
    for (h in holes) {
        h.green = greens.firstOrNull { inside(h.pin, it.poly) } ?: greens.minByOrNull { dist(h.pin, it.centre) }?.takeIf { dist(h.pin, it.centre) < 60 }
        for (a in hazards) if (a.poly.any { p -> h.line.zipWithNext().any { (x, y) -> segDist(p, x, y) < 35 } }) h.hazards.add(a)
    }
    // A course can have several loops sharing numbers (e.g. 18 + 9): keep the closest set per number later.
    return Course(holes.sortedBy { it.ref }, greens)
}

fun overpassQuery(p: LatLon, radius: Int = 2500): String = """
[out:json][timeout:40];
(way["golf"~"^(hole|green|bunker|water_hazard|lateral_water_hazard)$"](around:$radius,${p.lat},${p.lon});
 way["natural"="water"](around:${minOf(radius, 1500)},${p.lat},${p.lon}););
out geom tags;
""".trimIndent()

/** Green that contains p, or failing that the closest one whose centre is within maxM metres. */
fun greenAt(greens: List<Area>, p: LatLon, maxM: Double = 12.0): Area? =
    greens.firstOrNull { insidePoly(p, it.poly) } ?: greens.minByOrNull { dist(p, it.centre) }?.takeIf { dist(p, it.centre) <= maxM }

fun insidePoly(p: LatLon, poly: List<LatLon>): Boolean {
    var c = false; var j = poly.size - 1
    for (i in poly.indices) {
        val a = poly[i]; val b = poly[j]
        if ((a.lat > p.lat) != (b.lat > p.lat) && p.lon < (b.lon - a.lon) * (p.lat - a.lat) / (b.lat - a.lat) + a.lon) c = !c
        j = i
    }
    return c
}

/**
 * Holes the player taught the app on courses whose holes are not drawn in OpenStreetMap:
 * "standing on this green, it is hole N". Saved as the green's centre; turned back into a hole
 * (green only, no fairway line) whenever that green is in the loaded data.
 */
fun withAssignedGreens(c: Course, assigned: Map<Int, List<LatLon>>): Course {
    val extra = ArrayList<Hole>()
    for ((ref, points) in assigned) for (pt in points) {
        val g = c.greens.minByOrNull { dist(pt, it.centre) }?.takeIf { dist(pt, it.centre) < 25 } ?: continue
        // a real hole with this number already ends on this green: nothing to add
        if (c.holes.any { it.ref == ref && it.green === g }) continue
        extra.add(Hole(ref, null, listOf(g.centre, g.centre)).also { it.green = g; it.assignedByPlayer = true })
    }
    return if (extra.isEmpty()) c else Course((c.holes + extra).sortedBy { it.ref }, c.greens)
}
