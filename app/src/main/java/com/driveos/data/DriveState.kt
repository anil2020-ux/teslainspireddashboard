package com.driveos.data

import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.flow.MutableStateFlow

/** One GPS reading. */
data class RoadSign(val lat: Double, val lon: Double, val kind: String)

data class Fix(
    val lat: Double,
    val lon: Double,
    val speedMps: Float,
    val bearing: Float,
    val hasBearing: Boolean,
    val accuracy: Float,
    val time: Long,
) {
    val mph: Float get() = speedMps * 2.23694f
}

/** Live state shared between the background service and the screen. */
object DriveState {
    val fix = MutableStateFlow<Fix?>(null)
    val satellites = MutableStateFlow(0)
    val gpsEnabled = MutableStateFlow(true)

    val gpsDelayMs = MutableStateFlow(0L)
    /** Stop signs and traffic lights around the car. */
    val roadSigns = MutableStateFlow<List<RoadSign>>(emptyList())
    val stateCode = MutableStateFlow("TX")   // which state's road signs to draw
    val speedLimitMph = MutableStateFlow<Int?>(null)
    val roadName = MutableStateFlow<String?>(null)
    val wayId = MutableStateFlow<Long?>(null)
    val limitStatus = MutableStateFlow("Waiting for GPS")
    val overLimit = MutableStateFlow(false)
    val alertsMuted = MutableStateFlow(false)

    val weather = MutableStateFlow<Weather?>(null)

    @Volatile var projectionOpenedByUserAt = 0L
}

/** Map camera state that the map and the car marker share. */
object MapUi {
    val follow = MutableStateFlow(true)
    val markerPx = MutableStateFlow<Offset?>(null)
    val markerRotation = MutableStateFlow(0f)
    /** Counts taps that bring back the controls hidden while driving. */
    val peek = MutableStateFlow(0)
}

data class Weather(
    val location: String,
    val tempF: Int,
    val feelsF: Int,
    val code: Int,
    val windMph: Int,
    val windDir: String,
    val highF: Int,
    val lowF: Int,
    val rainPct: Int,
    val hourly: List<HourWeather>,
    val daily: List<DayWeather>,
    val updatedAt: Long,
    val lat: Double,
    val lon: Double,
)

data class HourWeather(val hour: Int, val code: Int, val tempF: Int, val rainPct: Int)
data class DayWeather(val label: String, val code: Int, val highF: Int, val lowF: Int, val rainPct: Int)
