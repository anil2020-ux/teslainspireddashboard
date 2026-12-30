package com.driveos.service

/**
 * How close the map sits. Wide on fast roads so you see the roads and towns around you,
 * close in as a turn or exit comes up, wide again once it's behind you.
 */
object SmartZoom {
    class View(val zoom: Double, val turning: Double)

    /** [toTurnM] is the distance to the next turn or exit, null without a route. */
    fun view(mph: Float, limitMph: Int?, toTurnM: Double?): View {
        // Slowing down on a fast road shouldn't snap the map shut, so lean on the limit while moving
        val weight = ((mph - 10f) / 20f).coerceIn(0f, 1f)
        val pace = mph + (((limitMph ?: 0) - mph).coerceAtLeast(0f)) * weight
        val cruise = between(pace.toDouble(), 20.0 to 17.6, 35.0 to 17.0, 45.0 to 16.3, 55.0 to 15.6, 65.0 to 15.0, 80.0 to 14.4)
        // No route: stand further back, so the streets around you are easy to read
        if (toTurnM == null) return View(between(pace.toDouble(), 20.0 to 16.6, 35.0 to 16.3, 45.0 to 15.8, 55.0 to 15.3, 65.0 to 14.8, 80.0 to 14.3), 0.0)
        // Both distances grow with speed: at 80 mph it starts about 1.5 miles out, at 30 mph about 900 m
        val mps = pace / 2.23694
        val near = maxOf(220.0, mps * 16)
        val far = maxOf(900.0, mps * 68)
        val t = ((far - toTurnM) / (far - near)).coerceIn(0.0, 1.0)
        // Exits taken fast need more road in view than a street corner
        val atTurn = between(pace.toDouble(), 30.0 to 19.0, 45.0 to 18.4, 70.0 to 17.5)
        return View(cruise + (maxOf(atTurn, cruise) - cruise) * t, t)
    }

    private fun between(x: Double, vararg stops: Pair<Double, Double>): Double {
        if (x <= stops.first().first) return stops.first().second
        for (i in 1 until stops.size) {
            val (x1, y1) = stops[i]
            val (x0, y0) = stops[i - 1]
            if (x <= x1) return y0 + (y1 - y0) * (x - x0) / (x1 - x0)
        }
        return stops.last().second
    }
}
