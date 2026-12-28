package com.driveos.service

import android.content.Context
import android.location.Location
import com.driveos.data.Fix
import com.driveos.data.TripsRepo

/**
 * Turns GPS fixes into trips.
 * A trip starts above 5 mph and ends when [ParkSense] says the car is parked, or when the service stops.
 * GPS jitter while parked and impossible jumps are thrown away.
 */
object TripTracker {
    private const val START_MPH = 5f
    private const val GPS_GAP_MS = 3 * 60_000L
    private const val SAVE_EVERY_MS = 15_000L
    private const val MIN_TRIP_MILES = 0.1

    private var tripId = -1L
    private var tripMiles = 0.0
    private var maxMph = 0f
    private var movingMs = 0L
    private var last: Fix? = null
    private var stillSince = 0L
    private var lastSave = 0L
    private var hadPower = false
    private var arrived = false

    val active: Boolean get() = tripId >= 0

    fun onFix(context: Context, f: Fix) {
        if (f.accuracy > 35f) return
        val now = f.time
        val prev = last
        last = f

        if (prev != null) {
            val dtMs = now - prev.time
            if (dtMs <= 0) return
            if (dtMs > GPS_GAP_MS) {
                if (tripId >= 0) endTrip(context, prev.time, prev)
                stillSince = 0L
                return
            }
            val out = FloatArray(1)
            Location.distanceBetween(prev.lat, prev.lon, f.lat, f.lon, out)
            val meters = out[0].toDouble()
            val impliedMps = meters / (dtMs / 1000.0)
            val moving = f.speedMps > 1.0f
            val plausible = impliedMps < 70.0 && dtMs < 60_000

            if (moving && plausible && meters > 0.5) {
                if (tripId < 0 && f.mph >= START_MPH) startTrip(now)
                if (tripId >= 0) {
                    val miles = meters / 1609.344
                    tripMiles += miles
                    TripsRepo.addMiles(miles)
                    movingMs += dtMs
                    if (f.mph > maxMph) maxMph = f.mph
                }
            }
        }

        if (f.speedMps > 1.0f) {
            stillSince = 0L
            arrived = false
            if (ParkSense.charging(context)) hadPower = true
        } else if (stillSince == 0L) stillSince = now
        // The route closes itself a few seconds after arriving, so remember that it happened
        if (NavRepo.nav.value?.arrived == true) arrived = true

        if (tripId >= 0) {
            val stopped = if (stillSince > 0) now - stillSince else 0L
            val parked = stopped > 0 && ParkSense.parked(
                stopped, hadPower && !ParkSense.charging(context), arrived,
                stopped >= 60_000 && ParkSense.offRoad(f), ParkSense.inJam(),
            )
            // The trip ended when the car stopped, not when we became sure of it
            if (parked) endTrip(context, stillSince, f)
            else if (now - lastSave > SAVE_EVERY_MS) save(now)
        }
    }

    fun finish(context: Context) {
        if (tripId >= 0) endTrip(context, System.currentTimeMillis(), last)
        TripsRepo.flushTotal()
    }

    private fun startTrip(now: Long) {
        tripId = TripsRepo.insert(now)
        tripMiles = 0.0
        maxMph = 0f
        movingMs = 0L
        lastSave = now
        hadPower = false
    }

    private fun save(now: Long) {
        TripsRepo.update(tripId, now, tripMiles, maxMph.toDouble(), movingMs / 1000)
        lastSave = now
        TripsRepo.refresh()
    }

    private fun endTrip(context: Context, now: Long, endpoint: Fix?) {
        // Keep the early stop snapshot for power loss, then finalize at the last good fix.
        if (endpoint != null && tripMiles >= MIN_TRIP_MILES) CarFeaturesRepo.saveParked(context, endpoint)
        if (tripMiles < MIN_TRIP_MILES) TripsRepo.delete(tripId)
        else TripsRepo.update(tripId, now, tripMiles, maxMph.toDouble(), movingMs / 1000)
        tripId = -1
        TripsRepo.flushTotal()
        TripsRepo.refresh()
    }
}
