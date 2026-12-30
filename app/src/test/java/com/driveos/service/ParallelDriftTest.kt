package com.driveos.service

import com.driveos.data.Fix
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParallelDriftTest {
    private val drift = ParallelDrift()
    private fun fix(second: Int) = Fix(0.0, 0.0, 29f, 358f, true, 8f, second * 1000L)

    private fun highway() {
        drift.update(fix(1), 4.0, 2.0)
        drift.update(fix(2), 5.0, 2.0)
    }

    @Test fun briefSidewaysJumpKeepsMarkerAndGuidanceTogether() {
        highway()
        for (second in 3..7) {
            val f = fix(second)
            assertTrue(drift.preferRoute(f, 38.0, 2.0))
            assertTrue(drift.update(f, 38.0, 2.0))
            repeat(10) { assertTrue(drift.preferRoute(f, 38.0, 2.0)) }
        }
        assertFalse(drift.update(fix(8), 3.0, 2.0))
    }

    @Test fun aParallelDepartureCannotBeHeldIndefinitely() {
        highway()
        for (second in 3..8) assertTrue(drift.update(fix(second), 55.0, 2.0))
        assertFalse(drift.update(fix(9), 55.0, 2.0))
        assertFalse(drift.update(fix(10), 55.0, 2.0))
    }

    @Test fun actualExitReleasesEarly() {
        highway()
        assertTrue(drift.update(fix(3), 25.0, 2.0))
        assertFalse(drift.update(fix(4), 47.0, 2.0))
        highwayAfterReset()
        assertTrue(drift.update(fix(3), 25.0, 2.0))
        assertFalse(drift.update(fix(4).copy(bearing = 34f), 32.0, 2.0))
    }

    private fun highwayAfterReset() {
        drift.reset()
        highway()
    }

    @Test fun requiresContinuousReliableHighwayTrack() {
        assertFalse(drift.update(fix(1), 33.0, 2.0))
        for (f in listOf(fix(6), fix(3).copy(hasBearing = false), fix(3).copy(speedMps = 12f),
            fix(3).copy(accuracy = 40f), fix(3).copy(bearing = 182f))) {
            highwayAfterReset()
            assertFalse(drift.update(f, 30.0, 2.0))
        }
        highwayAfterReset()
        assertFalse(drift.update(fix(3), 90.0, 2.0))
    }

    @Test fun offlineGuidanceAndMarkerIgnoreDriftButRecognizeAnExit() {
        val route = Route(doubleArrayOf(0.0, 0.1), doubleArrayOf(0.0, 0.0),
            doubleArrayOf(0.0, 11054.0), listOf(NavStep("Arrive", Turn.ARRIVE, 11054.0)), 400.0)
        val previous = GuidanceSignal.online.value
        GuidanceSignal.online.value = false
        NavRepo.nav.value = NavState(Place("End", "", 0.1, 0.0), route)
        val start = System.currentTimeMillis() - 7000
        fun sample(i: Int, offset: Double, heading: Float = 0f) =
            fix(i).copy(time = start + 900L * i, lat = (i + 1) * 0.00025, lon = offset / 111320, bearing = heading)
        try {
            NavRepo.onFix(sample(0, 0.0))
            NavRepo.onFix(sample(1, 0.0))
            for (i in 2..4) {
                val drifted = sample(i, 55.0)
                NavRepo.onFix(drifted)
                assertTrue(NavRepo.nav.value?.error == null)
                assertTrue(RoadSnap.snap(drifted, route.lats to route.lons).lon == 0.0)
            }
            NavRepo.onFix(sample(5, 0.0))
            NavRepo.onFix(sample(6, 55.0, 40f))
            assertTrue(NavRepo.nav.value?.error == null)
            NavRepo.onFix(sample(7, 80.0, 40f))
            assertTrue(NavRepo.nav.value?.error?.contains("Off route") == true)
        } finally {
            NavRepo.stop()
            GuidanceSignal.online.value = previous
        }
    }
}
