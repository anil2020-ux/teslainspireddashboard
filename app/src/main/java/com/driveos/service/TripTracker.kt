package com.driveos.service

import android.content.Context
import android.location.Location
import com.driveos.data.Fix
import com.driveos.data.DriveJournal
import com.driveos.data.DriveLog
import com.driveos.data.Drivers
import com.driveos.data.Prefs
import com.driveos.data.TripsRepo

/** Use external power as ignition where available. Battery-only devices retain ParkSense. */
object TripTracker {
    private const val MIN_TRIP_MILES = 0.1
    // null = battery-only fallback, false = ignition off
    private var log = DriveLog()
    private var powered: Boolean? = null
    private var unpluggedInMotion = false
    private var last: Fix? = null
    private var start = 0L
    private var tripId = -1L
    private var miles = 0.0
    private var segments = 0
    private var mpg = 1f
    private var maxMph = 0f
    private var movingMs = 0L
    private var stillSince = 0L
    private var lastSave = 0L
    private var arrived = false

    fun homeDriver(context: Context) = log.driver?.takeIf { driver ->
        val fix = last ?: return@takeIf false
        qualified && Prefs.farewellEnabled(context, driver.id) &&
            DriveMoments.atHome(fix, CarFeaturesRepo.home(context, driver.id), System.currentTimeMillis())
    }

    fun connected() {
        if (start == 0L) last = null
        unpluggedInMotion = false
        powered = true
    }

    fun disconnected(context: Context, moving: Boolean = false) {
        // A loose plug at speed should not split a drive.
        if (moving) {
            unpluggedInMotion = true
            return
        }
        finish(context)
        powered = false
    }

    /** The car is clearly moving with the power off, so count it. Parking is then judged by ParkSense. */
    fun rolling() {
        if (powered != false) return
        last = null
        powered = null
    }

    fun onFix(context: Context, f: Fix) {
        if (f.accuracy > 35f || powered == false) return
        val prev = last
        if (prev == null) {
            if (powered == null && ParkSense.charging(context)) powered = true
            last = f
            return
        }
        val dt = f.time - prev.time
        if (dt <= 0) return
        if (dt > 180_000 && powered != true) finish(context)
        last = f
        val moving = f.speedMps > 1f
        if (moving && dt < 60_000) {
            val out = FloatArray(1)
            Location.distanceBetween(prev.lat, prev.lon, f.lat, f.lon, out)
            val meters = out[0].toDouble()
            if (meters > 0.5 && meters * 1000 / dt < 70 && (start != 0L || f.mph >= 5f)) {
                if (start == 0L) {
                    start = prev.time
                    mpg = Prefs.settings.value.mpg.coerceAtLeast(1f)
                }
                val delta = meters / 1609.344
                val alreadyCounting = qualified
                if (stillSince != 0L && f.time - stillSince >= 60_000) log.mark(prev, true)
                log.move(prev, f, delta, Drivers.active.value, Prefs.settings.value.recordReplay)
                miles += delta
                segments++
                movingMs += dt
                maxMph = maxOf(maxMph, f.mph)
                // Credit pending mileage once, after movement is confirmed.
                if (qualified) TripsRepo.addMiles(if (alreadyCounting) delta else miles)
            }
        }
        if (unpluggedInMotion && !moving) {
            disconnected(context)
            return
        }
        if (start == 0L) return
        val justStopped = !moving && stillSince == 0L
        if (moving) {
            stillSince = 0L
            arrived = false
        } else if (justStopped) stillSince = f.time
        if (NavRepo.nav.value?.arrived == true) arrived = true
        val stopped = if (moving) 0L else f.time - stillSince
        if (powered != true && stopped > 0 && ParkSense.parked(
                stopped, false, arrived, stopped >= 60_000 && ParkSense.offRoad(f), ParkSense.inJam()
            )) {
            finish(context)
        } else if (qualified && (tripId < 0 || justStopped || moving && f.time - lastSave >= 15_000)) {
            save(context, f, false)
        }
    }

    private val qualified get() = segments >= 2 && miles >= MIN_TRIP_MILES

    private fun save(context: Context, f: Fix, finished: Boolean) {
        val end = if (stillSince > 0) stillSince else f.time
        tripId = TripsRepo.checkpoint(tripId, start, end, miles, maxMph.toDouble(), movingMs / 1000, miles / mpg)
        if (tripId >= 0) {
            if (finished || stillSince > 0) log.mark(f.copy(time = end))
            DriveJournal.checkpoint(tripId, log.pending, log.shares)
            log.pending.clear()
        }
        lastSave = f.time
        CarFeaturesRepo.saveParked(context, f, finished)
        TripsRepo.refresh()
    }

    fun finish(context: Context) {
        if (qualified) last?.let { save(context, it, true) }
        TripsRepo.flushTotal()
        last = null
        log = DriveLog()
        start = 0L
        tripId = -1L
        miles = 0.0
        segments = 0
        maxMph = 0f
        movingMs = 0L
        stillSince = 0L
        lastSave = 0L
        arrived = false
        unpluggedInMotion = false
        powered = null
    }
}
