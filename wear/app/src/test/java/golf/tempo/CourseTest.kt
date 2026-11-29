package golf.tempo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A fake par-4 running due north, 400 m long, with a round green (r = 15 m) and a fairway bunker. */
class CourseTest {
    private val o = LatLon(40.45, -3.70)
    private fun at(northM: Double, eastM: Double = 0.0) =
        LatLon(o.lat + northM / 110_540.0, o.lon + eastM / (111_320.0 * Math.cos(Math.toRadians(o.lat))))

    private fun ring(cn: Double, ce: Double, r: Double) =
        (0..24).joinToString(",") { i -> val a = 2 * Math.PI * i / 24; at(cn + r * Math.cos(a), ce + r * Math.sin(a)).let { """{"lat":${it.lat},"lon":${it.lon}}""" } }

    private fun json(): String {
        val tee = at(0.0); val mid = at(200.0); val pin = at(400.0)
        val line = listOf(tee, mid, pin).joinToString(",") { """{"lat":${it.lat},"lon":${it.lon}}""" }
        return """{"elements":[
          {"type":"way","tags":{"golf":"hole","ref":"7","par":"4"},"geometry":[$line]},
          {"type":"way","tags":{"golf":"green"},"geometry":[${ring(400.0, 0.0, 15.0)}]},
          {"type":"way","tags":{"golf":"bunker"},"geometry":[${ring(250.0, 20.0, 6.0)}]},
          {"type":"way","tags":{"golf":"bunker"},"geometry":[${ring(250.0, 300.0, 6.0)}]}
        ]}"""
    }

    @Test fun parsesHoleGreenAndHazards() {
        val c = parseCourse(json())
        val h = c.hole(7)!!
        assertEquals(4, h.par)
        assertNotNull(h.green)
        assertEquals("only the bunker beside the fairway belongs to the hole", 1, h.hazards.size)
    }

    @Test fun frontCentreBackFromTee() {
        val h = parseCourse(json()).hole(7)!!
        val y = yardage(h, at(0.0))
        assertEquals(400.0, y.centre.toDouble(), 2.0)
        assertEquals(385.0, y.front!!.toDouble(), 2.0)
        assertEquals(415.0, y.back!!.toDouble(), 2.0)
        assertEquals(1, y.hazards.size)
        assertTrue(y.hazards[0].front in 240..252)
    }

    @Test fun hazardBehindIsHidden() {
        val h = parseCourse(json()).hole(7)!!
        val y = yardage(h, at(300.0))
        assertEquals(100.0, y.centre.toDouble(), 2.0)
        assertEquals(0, y.hazards.size)
    }

    @Test fun nearestHole() {
        val c = parseCourse(json())
        assertEquals(7, c.nearestHole(at(150.0, 10.0))!!.ref)
    }
}
