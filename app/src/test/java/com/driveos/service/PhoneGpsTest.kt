package com.driveos.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneGpsTest {
    @Test fun readsAPhoneLine() {
        val f = PhoneGps.parse("GPS,30.2672000,-97.7431000,13.41,182.5,4.0,250", 1_000_000L)!!
        assertEquals(30.2672, f.lat, 1e-7)
        assertEquals(13.41f, f.speedMps, 0.001f)
        assertTrue(f.hasBearing)
        assertEquals(999_750L, f.time)
    }

    @Test fun noBearingWhenParked() {
        assertTrue(!PhoneGps.parse("GPS,30.0,-97.0,0.00,-1.0,8.0,0", 0L)!!.hasBearing)
    }

    @Test fun ignoresKeepAlivesAndRubbish() {
        for (bad in listOf("WAIT", "", "GPS,1,2", "GPS,95.0,0,0,0,5,0", "GPS,30,-97,NaN,0,5,0", "GPS,30,-97,1,0,5,60000"))
            assertNull(bad, PhoneGps.parse(bad, 0L))
    }
}
