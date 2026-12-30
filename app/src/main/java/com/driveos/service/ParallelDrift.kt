package com.driveos.service

import com.driveos.data.Fix
import kotlin.math.abs

/** Short grace period for an established highway track that jumps sideways without turning.
 * Only navigation fixes advance this state. Marker redraws can read it without counting twice.
 */
internal class ParallelDrift {
    private var last = -1L
    private var aligned = 0
    private var since = -1L
    private var initialOffset = 0.0
    private var holding = false

    fun reset() {
        last = -1L
        aligned = 0
        since = -1L
        holding = false
    }

    private fun parallel(f: Fix, bearing: Double): Boolean =
        f.speedMps >= 18f && f.hasBearing && f.accuracy in 0f..35f &&
            abs((bearing - f.bearing + 540.0) % 360.0 - 180.0) <= 15.0

    fun preferRoute(f: Fix, offset: Double, bearing: Double): Boolean {
        if (last < 0 || f.time - last !in 0L..3000L || !parallel(f,bearing)) return false
        if (f.time == last) return holding && offset <= 75
        return aligned >= 2 && offset <= 75 && (since < 0 ||
            (f.time - since < 6000 && offset < initialOffset + 20))
    }

    fun update(f: Fix, offset: Double, bearing: Double): Boolean {
        if (f.time <= last) return holding
        if (f.time - last > 3000 || !parallel(f,bearing)) reset()
        if (offset <= 12 && parallel(f,bearing)) {
            since = -1L
            aligned = (aligned + 1).coerceAtMost(2)
            holding = false
        } else if (preferRoute(f,offset,bearing)) {
            if (since < 0) {
                since = f.time
                initialOffset = offset
            }
            holding = true
        } else {
            reset()
        }
        last = f.time
        return holding
    }
}
