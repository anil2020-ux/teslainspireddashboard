package com.driveos.service

import kotlin.math.exp
import kotlin.math.min

/** Cumulative provider times, including any traffic already priced into the route. */
internal class RouteTiming(val meters: Double, val seconds: Double, samples: List<Pair<Double, Double>>) {
    private val points = buildList<Pair<Double, Double>> {
        add(0.0 to 0.0)
        for ((m, t) in samples) {
            if (m > last().first && m < meters && t > last().second && t < seconds) add(m to t)
        }
        add(meters to seconds)
    }

    fun remaining(at: Double): Double {
        if (at >= meters) return 0.0
        if (at <= 0) return seconds
        val index = points.binarySearchBy(at) { it.first }
        if (index >= 0) return seconds - points[index].second
        val (m0, t0) = points[-index - 2]
        val (m1, t1) = points[-index - 1]
        return seconds - (t0 + (t1 - t0) * (at - m0) / (m1 - m0))
    }
}

/** Smooth the driver's pace relative to the current road. Only extrapolate three minutes ahead. */
internal class DriveEta {
    private var lastTime = 0L
    private var pace = 1.0

    fun estimate(plan: RouteTiming, at: Double, time: Long, speed: Float, accuracy: Float): Double {
        val base = plan.remaining(at)
        if (base <= 0) return 0.0
        val dt = (time - lastTime) / 1000.0
        if (dt > 30) pace = 1.0
        if (dt > 0 && dt <= 30 && accuracy <= 35f && speed in 0f..70f) {
            val ahead = min(300.0, plan.meters - at)
            val expected = ahead / (base - plan.remaining(at + ahead)).coerceAtLeast(0.1)
            // A stopped car already pushes the arrival clock later every second.
            // Ease toward neutral at a light instead of projecting zero speed down the road.
            val relative = if (speed < 1f) 1.0 else (speed / expected).coerceIn(0.5, 1.5)
            pace += (relative - pace) * (1 - exp(-min(dt, 5.0) / 22.0))
        }
        if (time > lastTime) lastTime = time
        return base + min(base, 180.0) * (1.0 / pace - 1.0)
    }
}
