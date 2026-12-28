package com.driveos.service

import com.driveos.data.DriveState
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/** Is it dark outside? Worked out from where the sun is, so it follows the seasons and needs no internet. */
object DayNight {
    fun isNight(): Boolean {
        val f = DriveState.fix.value
            // No position yet: go by the clock
            ?: return Calendar.getInstance().get(Calendar.HOUR_OF_DAY).let { it < 7 || it >= 18 }
        return sunHeight(f.lat, f.lon, System.currentTimeMillis()) < -0.833
    }

    /** Degrees of the sun above the horizon. Good to within about a degree. */
    fun sunHeight(lat: Double, lon: Double, millis: Long): Double {
        val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = millis }
        val day = utc.get(Calendar.DAY_OF_YEAR)
        val hours = utc.get(Calendar.HOUR_OF_DAY) + utc.get(Calendar.MINUTE) / 60.0
        val rad = PI / 180
        val tilt = -23.44 * cos(360.0 / 365 * (day + 10) * rad)
        val b = 360.0 / 365 * (day - 81) * rad
        val drift = 9.87 * sin(2 * b) - 7.53 * cos(b) - 1.5 * sin(b)   // minutes the sun runs ahead of the clock
        val angle = 15 * (hours + lon / 15 + drift / 60 - 12)
        return asin(sin(lat * rad) * sin(tilt * rad) + cos(lat * rad) * cos(tilt * rad) * cos(angle * rad)) / rad
    }
}
