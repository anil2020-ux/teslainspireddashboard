package com.driveos.service

import com.driveos.data.DayWeather
import com.driveos.data.HourWeather
import com.driveos.data.Weather
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** Weather from Open-Meteo (free, no key). Data credit: Open-Meteo.com, CC BY 4.0. */
object WeatherRepo {

    fun fetch(lat: Double, lon: Double): Weather {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m,wind_direction_10m" +
            "&hourly=temperature_2m,precipitation_probability" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
            "&temperature_unit=fahrenheit&wind_speed_unit=mph&timezone=auto&forecast_days=4"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 15_000
            setRequestProperty("User-Agent", "DriveOS/0.1")
        }
        try {
            if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")
            val j = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val cur = j.getJSONObject("current")
            val hourly = j.getJSONObject("hourly")
            val daily = j.getJSONObject("daily")

            val hTimes = hourly.getJSONArray("time")
            val hTemps = hourly.getJSONArray("temperature_2m")
            val hRain = hourly.getJSONArray("precipitation_probability")
            val nowHour = cur.getString("time").take(13) + ":00"
            var start = 0
            for (i in 0 until hTimes.length()) if (hTimes.getString(i) == nowHour) { start = i; break }
            val hours = (1..5).mapNotNull { k ->
                val i = start + k
                if (i >= hTimes.length()) null else HourWeather(
                    label = hourLabel(hTimes.getString(i)),
                    tempF = hTemps.optDouble(i, 0.0).roundToInt(),
                    rainPct = hRain.optInt(i, 0),
                )
            }

            val dTimes = daily.getJSONArray("time")
            val days = (1 until dTimes.length()).map { i ->
                DayWeather(
                    label = LocalDate.parse(dTimes.getString(i)).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()),
                    code = daily.getJSONArray("weather_code").optInt(i, 0),
                    highF = daily.getJSONArray("temperature_2m_max").optDouble(i, 0.0).roundToInt(),
                    lowF = daily.getJSONArray("temperature_2m_min").optDouble(i, 0.0).roundToInt(),
                    rainPct = daily.getJSONArray("precipitation_probability_max").optInt(i, 0),
                )
            }

            return Weather(
                tempF = cur.getDouble("temperature_2m").roundToInt(),
                feelsF = cur.getDouble("apparent_temperature").roundToInt(),
                code = cur.getInt("weather_code"),
                windMph = cur.getDouble("wind_speed_10m").roundToInt(),
                windDir = compass(cur.optDouble("wind_direction_10m", 0.0).toFloat()),
                highF = daily.getJSONArray("temperature_2m_max").optDouble(0, 0.0).roundToInt(),
                lowF = daily.getJSONArray("temperature_2m_min").optDouble(0, 0.0).roundToInt(),
                rainPct = daily.getJSONArray("precipitation_probability_max").optInt(0, 0),
                hourly = hours,
                daily = days,
                updatedAt = System.currentTimeMillis(),
                lat = lat, lon = lon,
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun hourLabel(iso: String): String {
        val h = iso.substring(11, 13).toInt()
        return when {
            h == 0 -> "12 AM"
            h < 12 -> "$h AM"
            h == 12 -> "12 PM"
            else -> "${h - 12} PM"
        }
    }

    fun describe(code: Int): String = when (code) {
        0 -> "Clear"
        1 -> "Mostly clear"
        2 -> "Partly cloudy"
        3 -> "Cloudy"
        45, 48 -> "Fog"
        in 51..57 -> "Drizzle"
        in 61..67 -> "Rain"
        in 71..77 -> "Snow"
        in 80..82 -> "Showers"
        85, 86 -> "Snow showers"
        in 95..99 -> "Thunderstorm"
        else -> "—"
    }

    fun compass(deg: Float): String {
        val dirs = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        return dirs[(((deg % 360) + 360) % 360 / 45f + 0.5f).toInt() % 8]
    }
}
