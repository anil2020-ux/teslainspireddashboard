package com.driveos.data

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveMileageTest {
    @Test fun offlineMileageUpdatesBeforeCheckpointAndSurvivesRestore() {
        var saved = 50.0
        val counter = LiveMileage { saved = it }
        counter.restore(saved)
        val s = AppSettings(odometerBase = 50000f, odometerBaseTotal = 50f,
            fillTotal = 50f, fuelGal = 2f, mpg = 20f)
        counter.add(0.1)
        counter.add(0.01)
        val live = counter.readings.value
        assertEquals(50.1, saved, 0.0001)
        assertEquals(50000.11, VehicleMath.odometer(s, live)!!, 0.0001)
        assertEquals(39.89, VehicleMath.rangeMiles(s, live), 0.0001)
        assertEquals(1.9945, VehicleMath.gallonsLeft(s, live), 0.0001)
        counter.add(Double.NaN)
        counter.add(-1.0)
        counter.flush()
        val restarted = LiveMileage { saved = it }
        restarted.restore(saved)
        assertEquals(live, restarted.readings.value, 0.0001)
    }
}
