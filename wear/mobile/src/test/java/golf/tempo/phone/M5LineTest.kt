package golf.tempo.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class M5LineTest {
    @Test fun puttWithTrace() {
        val (p, t) = parseM5Putt("PUTT -1.25,2.10,1.350,12.0,620,295,1765750000000,3.2,1.40#1|3|0,0;-50,2;-120,5;-60,3;0,1;40,-1")!!
        assertEquals(-1.25, p.faceDeg, 1e-9); assertEquals(2.1, p.tempo, 1e-9); assertEquals(620, p.backMs)
        assertEquals(1765750000000L, p.ts); assertEquals(1.4, p.pathDeg, 1e-9); assertTrue(p.fromM5)
        assertNotNull(t); assertEquals(6, t!!.along.size); assertEquals(-0.12, t.along[2], 1e-9); assertEquals(3, t.impact)
    }

    @Test fun pathNotCalibratedAndNoTrace() {
        val (p, t) = parseM5Putt("PUTT 0.50,1.90,1.1,10.0,600,310,1765750001000,2.0,NaN")!!
        assertTrue(p.pathDeg.isNaN()); assertNull(t)
    }

    @Test fun otherLines() {
        assertNull(parseM5Putt("INFO fw=0.2 bat=80 lefty=0 path=si"))
        assertNull(parseM5Putt("END"))
        assertEquals(mapOf("fw" to "0.2", "bat" to "80", "lefty" to "0", "path" to "si"), parseM5Info("INFO fw=0.2 bat=80 lefty=0 path=si"))
    }
}
