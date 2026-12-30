package com.driveos.service

import com.driveos.data.Fix
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Puts the drawn car on the road, the way Google and Tesla do. GPS is often a few metres off.
 * Only the picture moves: speed, trips and directions still use the real reading.
 */
object RoadSnap {
    class Spot(val lat: Double, val lon: Double, val bearing: Float?)
    private class Hit(val lat: Double, val lon: Double, val d: Double, val bearing: Float, val id: Long)

    private var lastId: Long? = null

    /** [route] is the line being driven, if there is one, as latitudes and longitudes. It wins over other roads. */
    fun snap(f: Fix, route: Pair<DoubleArray, DoubleArray>?): Spot {
        val moving = f.speedMps > 3f
        // Creeping or stopped: only hold on to a road we were already on, so a parked car isn't dragged to the street
        if (!moving && lastId == null) return Spot(f.lat, f.lon, null)
        val reach = if (moving) (f.accuracy * 1.5).coerceIn(18.0, 30.0) else 10.0
        val heading = if (moving && f.hasBearing) f.bearing else null
        val cosLat = cos(Math.toRadians(f.lat))
        var best: Hit? = null
        var bestScore = Double.MAX_VALUE

        fun segment(id: Long, aLat: Double, aLon: Double, bLat: Double, bLon: Double, oneway: Boolean) {
            val ax = (aLon - f.lon) * cosLat * 111_320.0
            val ay = (aLat - f.lat) * 110_540.0
            val dx = (bLon - aLon) * cosLat * 111_320.0
            val dy = (bLat - aLat) * 110_540.0
            val len2 = dx * dx + dy * dy
            if (len2 == 0.0) return
            val t = (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val px = ax + t * dx
            val py = ay + t * dy
            val d = sqrt(px * px + py * py)
            if (d > reach && (id != ROUTE || d > 75 || heading == null)) return
            var along = ((Math.toDegrees(atan2(dx, dy)) + 360) % 360).toFloat()
            if (heading != null) {
                var diff = abs(along - heading) % 360
                if (diff > 180) diff = 360 - diff
                if (!oneway && diff > 90) { diff = 180 - diff; along = (along + 180) % 360 }
                if (diff > 40) return   // a cross street, or turning off it
            }
            if (d > reach && !NavRepo.preferRoute(f, d, along)) return
            // Stay on the same road unless another is clearly closer
            val score = d - if (id == lastId) 8.0 else 0.0
            if (score < bestScore) {
                bestScore = score
                best = Hit(aLat + t * (bLat - aLat), aLon + t * (bLon - aLon), d, along, id)
            }
        }

        if (route != null) {
            val (lats, lons) = route
            for (i in 0 until lats.size - 1) segment(ROUTE, lats[i], lons[i], lats[i + 1], lons[i + 1], true)
        }
        val onRoute = best
        if (onRoute != null && NavRepo.preferRoute(f, onRoute.d, onRoute.bearing))
            return Spot(onRoute.lat, onRoute.lon, onRoute.bearing).also { lastId = ROUTE }
        best = null
        bestScore = Double.MAX_VALUE
        // Also look at the other roads: beside a freeway, the frontage road may be the closer one by far
        if (onRoute == null || (f.accuracy < 20 && onRoute.d > 12)) SpeedLimitRepo.forEachSegment(::segment)
        val other = best
        val hit = if (onRoute != null && (other == null || other.d > onRoute.d - 10)) onRoute else other
        lastId = hit?.id
        return if (hit == null) Spot(f.lat, f.lon, null) else Spot(hit.lat, hit.lon, if (heading != null) hit.bearing else null)
    }

    private const val ROUTE = -1L
}
