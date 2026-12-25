package golf.tempo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Sanity checks on the courses shipped inside the app (OpenStreetMap data). */
class BundledCoursesTest {
    private fun load(id: String) = parseCourse(File("src/main/assets/courses/$id.json").readText())

    private fun length(h: Hole) = h.line.zipWithNext().sumOf { (a, b) -> dist(a, b) }

    @Test fun centroNacional() {
        val c = load("cng")
        assertEquals((1..18).toList(), c.holes.map { it.ref })
        for (h in c.holes) {
            assertNotNull("green for hole ${h.ref}", h.green)
            println("CNG ${h.ref} par ${h.par} ${length(h).toInt()} m, ${h.hazards.size} hazards")
        }
        assertTrue(c.holes.all { length(it) in 80.0..620.0 })
    }

    @Test fun barberan() {
        val c = load("barberan")
        assertEquals((1..9).toList(), c.holes.map { it.ref })
        for (h in c.holes) println("Barberán ${h.ref} par ${h.par} ${length(h).toInt()} m, green ${h.green != null}")
    }

    @Test fun olivarHasGreensButNoHoles() {
        val c = load("olivar")
        assertEquals(0, c.holes.size)
        assertTrue(c.greens.size >= 18)
    }

    @Test fun encinHasItsGreens() {
        val c = load("encin")
        assertEquals(0, c.holes.size)   // OpenStreetMap has its greens, not its holes (yet)
        assertEquals(18, c.greens.size)
        assertTrue(c.greens.all { dist(it.centre, LatLon(40.5215, -3.3130)) < 1500 })
    }
}
