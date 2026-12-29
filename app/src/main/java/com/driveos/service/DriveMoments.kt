package com.driveos.service

import android.content.Context
import com.driveos.data.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.*

internal data class Farewell(val greeting: String, val distance: String, val wish: String)
internal object DriveMoments {
    val goodbye = MutableStateFlow<Farewell?>(null)
    val departure = MutableStateFlow<Place?>(null)

    fun atHome(f: Fix, home: Place?, now: Long): Boolean {
        if (home == null || f.accuracy !in 0f..35f || f.speedMps > 1f || now-f.time !in 0L..30_000L) return false
        return hypot((f.lat-home.lat)*110540,(f.lon-home.lon)*111320*cos(Math.toRadians(home.lat))) <= 100
    }

    fun farewell(driver: Driver) {
        val name = driver.name.takeUnless { it.lowercase() in listOf("driver","owner","me") }
        val greeting = (if (DayNight.isNight()) "Good night" else "Welcome home") + name?.let { ", $it" }.orEmpty()
        val metric = Prefs.settings.value.metric
        val miles = DriveJournal.today(driver.id)
        val distance = "%.1f".format(if (metric) miles*1.609344 else miles) + if (metric) " kilometers" else " miles"
        val weather = DriveState.weather.value?.takeIf { System.currentTimeMillis()-it.updatedAt in 0L..1_800_000L }
        val wish = when {
            weather != null && weather.feelsF <= 45 -> "Stay warm."
            weather != null && weather.feelsF >= 90 -> "Stay cool."
            DayNight.isNight() -> "Sleep well."
            else -> "Enjoy the rest of your day."
        }
        departure.value = null
        goodbye.value = Farewell(greeting, distance, wish)
        if (!DriveState.alertsMuted.value && !Prefs.settings.value.alertsOnly)
            NavRepo.say("$greeting. You drove $distance today. $wish")
    }

    fun briefing(context: Context, n: NavState, weather: RouteWeather.Alert?): List<String> = buildList {
        val r = n.route ?: return@buildList
        val s = Prefs.settings.value
        if (r.delaySec >= 180) add("Traffic adds ${(r.delaySec / 60.0).roundToInt()} min")
        if (r.toll) add("Toll road on route")
        if (weather != null) add("${weather.kind} in about ${weather.minutes} min")
        if (s.fillTotal >= 0f) {
            val reserve = VehicleMath.rangeMiles(s, TripsRepo.totalMiles) - n.remainM / 1609.344
            if (reserve < 40) add(if (reserve < 0) "Refuel before arrival" else "Low fuel at arrival")
        }
        val level = context.getSystemService(android.os.BatteryManager::class.java)
            ?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (level != null && level in 1..20 && !ParkSense.charging(context)) add("Tablet battery $level% · Connect power")
        if (isEmpty()) add(if (r.live) "No major traffic delay reported" else "Live traffic unavailable")
    }
}
