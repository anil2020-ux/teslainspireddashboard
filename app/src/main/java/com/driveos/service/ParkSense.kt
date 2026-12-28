package com.driveos.service

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.driveos.data.Fix
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Tells parking apart from sitting in traffic. The car's power going off is the surest sign,
 * then arriving, then standing away from any road. Stopped on a road, it waits a long time.
 */
object ParkSense {
    private const val POWER_MS = 20_000L
    private const val ARRIVED_MS = 60_000L
    private const val OFF_ROAD_MS = 3 * 60_000L
    private const val ON_ROAD_MS = 15 * 60_000L
    private const val OFF_ROAD_M = 25.0

    fun parked(stoppedMs: Long, powerCut: Boolean, arrived: Boolean, offRoad: Boolean, inJam: Boolean): Boolean = when {
        powerCut -> stoppedMs >= POWER_MS
        arrived -> stoppedMs >= ARRIVED_MS
        inJam -> false
        offRoad -> stoppedMs >= OFF_ROAD_MS
        else -> stoppedMs >= ON_ROAD_MS
    }

    fun charging(context: Context): Boolean =
        (context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

    /** False when no roads are loaded, since then there is nothing to judge by. */
    fun offRoad(f: Fix): Boolean {
        val east = cos(Math.toRadians(f.lat)) * 111_320.0
        var nearest = Double.MAX_VALUE
        SpeedLimitRepo.forEachSegment { _, aLat, aLon, bLat, bLon, _ ->
            val ax = (aLon - f.lon) * east
            val ay = (aLat - f.lat) * 110_540.0
            val dx = (bLon - aLon) * east
            val dy = (bLat - aLat) * 110_540.0
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            nearest = minOf(nearest, hypot(ax + t * dx, ay + t * dy))
        }
        return nearest != Double.MAX_VALUE && nearest > OFF_ROAD_M
    }

    /** Live traffic shows a slow stretch where the car is, or just ahead. Only known on a route. */
    fun inJam(): Boolean {
        val n = NavRepo.nav.value ?: return false
        val r = n.route ?: return false
        val at = r.meters - n.remainM
        return r.jams.any { it.incident == null && at >= it.from - 300 && at <= it.to }
    }
}
