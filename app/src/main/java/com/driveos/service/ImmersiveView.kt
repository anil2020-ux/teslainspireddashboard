package com.driveos.service

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

/** Opt-in follow camera only. No changes to the GPS fix, road matching or route progress. */
internal object ImmersiveView {
    data class Frame(val zoom: Double, val pitch: Double, val verticalOffset: Double)

    fun frame(mph: Float, turnMeters: Double, zoomTrim: Float, carY: Int): Frame {
        val speed = mph.toDouble().coerceIn(0.0, 85.0)
        // Gradually reveal the intersection in the final eight seconds. Avoid a zoom jump
        // when the driver brakes by retaining a minimum urban approach distance.
        val approach = (1 - turnMeters / (speed * 3.58).coerceAtLeast(110.0)).coerceIn(0.0, 1.0)
        val turn = approach * approach * (3 - 2 * approach)
        val cruise = 19.65 - (speed - 15.0).coerceAtLeast(0.0) * 0.032
        return Frame(
            zoom = (cruise - 0.6 - 0.66 * turn + zoomTrim.coerceIn(-4f, 1f)).coerceIn(13.0, 20.2),
            pitch = 60.0 - 9.0 * turn,
            verticalOffset = (0.216 - turn * 0.074 + carY * 0.0015).coerceIn(0.04, 0.264),
        )
    }

    /** Blend toward the next short stretch, with a small angular limit at hairpins or GPS drift. */
    fun bearing(route: Route, remaining: Double, mps: Float, heading: Double): Double {
        if (mps < 2f || remaining < 5.0 || route.along.size < 2) return heading
        val at = (route.meters - remaining).coerceIn(0.0, route.meters)
        fun point(meters: Double): Pair<Double, Double> {
            val i = route.along.binarySearch(meters).let { if (it < 0) -it - 1 else it }
                .coerceIn(1, route.along.lastIndex)
            val t = (meters - route.along[i - 1]) / (route.along[i] - route.along[i - 1]).coerceAtLeast(0.001)
            fun sample(v: DoubleArray) = v[i - 1] + (v[i] - v[i - 1]) * t
            return sample(route.lats) to sample(route.lons)
        }
        val (lat, lon) = point(at)
        val (aheadLat, aheadLon) = point(minOf(route.meters, at + (mps * 1.4).coerceIn(10.0, 42.0)))
        val x = (aheadLon - lon) * cos(Math.toRadians(lat))
        val y = aheadLat - lat
        if (hypot(x, y) < 0.000025) return heading
        val tangent = Math.toDegrees(atan2(x, y))
        val delta = Math.IEEEremainder(tangent - heading, 360.0)
        if (kotlin.math.abs(delta) > 100) return heading
        return (heading + (delta * 0.55).coerceIn(-14.0, 14.0) + 360.0) % 360.0
    }
}
