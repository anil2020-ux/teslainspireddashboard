package com.driveos.service

import com.driveos.data.DriveState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/** Forecast points are relative to arrival time, even across time zones and traffic refreshes. */
object RouteWeather {
    data class Sample(val lat: Double, val lon: Double, val seconds: Int, val remaining: Double)
    data class Alert(val kind: String, val minutes: Int, val duration: Int)
    internal data class Forecast(val sample: Sample, val kind: String?)
    val ahead = MutableStateFlow<Alert?>(null)
    private var generation = 0
    private var refreshAt = 0L
    private var forecasts = emptyList<Forecast>()
    private var fetched = 0L
    private val spoken = mutableSetOf<String>()

    fun reset() {
        generation++
        refreshAt = 0L
        forecasts = emptyList()
        spoken.clear()
        ahead.value = null
    }

    internal fun samples(n: NavState): List<Sample> {
        val r = n.route ?: return emptyList()
        if (r.along.size < 2 || n.remainSec < 30 || n.remainM <= 0) return emptyList()
        val start = (r.meters - n.remainM).coerceAtLeast(0.0)
        val total = r.timing.remaining(start)
        if (total <= 0) return emptyList()
        return listOf(5, 15, 30, 45, 60, 90, 120).map { minOf(it * 60, n.remainSec.roundToInt()) }
            .distinct().map { seconds ->
                val target = total * (1 - seconds / n.remainSec).coerceAtLeast(0.0)
                var lo = start
                var hi = r.meters
                repeat(24) {
                    val mid = (lo + hi) / 2
                    if (r.timing.remaining(mid) > target) lo = mid else hi = mid
                }
                val i = r.along.binarySearch(hi).let { if (it < 0) -it - 1 else it }.coerceIn(1, r.along.lastIndex)
                val t = (hi - r.along[i - 1]) / (r.along[i] - r.along[i - 1]).coerceAtLeast(0.001)
                fun value(v: DoubleArray) = v[i - 1] + (v[i] - v[i - 1]) * t
                Sample(value(r.lats), value(r.lons), seconds, r.meters - hi)
            }
    }

    internal fun hazard(code: Int, visibility: Double, wind: Double, gust: Double): String? = when {
        code in 95..99 -> "Thunderstorms"
        code in listOf(56, 57, 66, 67) -> "Freezing rain"
        code in 71..77 || code in 85..86 -> "Snow"
        code == 45 || code == 48 -> "Fog"
        code == 65 || code == 82 -> "Heavy rain"
        visibility in 0.0..500.0 -> "Low visibility"
        wind >= 30 || gust >= 40 -> "Strong wind"
        code in 51..55 || code in 61..63 || code in 80..81 -> "Rain"
        else -> null
    }

    private fun fetch(points: List<Sample>, now: Long): List<Forecast> {
        fun coords(select: (Sample) -> Double) = points.joinToString(",") { "%.3f".format(Locale.US, select(it)) }
        val url = "https://api.open-meteo.com/v1/forecast?latitude=" + coords { it.lat } +
            "&longitude=" + coords { it.lon } +
            "&hourly=weather_code,visibility,wind_speed_10m,wind_gusts_10m&wind_speed_unit=mph" +
            "&timeformat=unixtime&timezone=GMT&forecast_days=2"
        return parse(NavRepo.get(url, 10_000).trim(), points, now)
    }

    internal fun parse(raw: String, points: List<Sample>, now: Long): List<Forecast> {
        val results = if (raw.startsWith("[")) JSONArray(raw) else JSONArray().put(JSONObject(raw))
        return points.mapIndexed { index, sample ->
            val h = results.getJSONObject(index).getJSONObject("hourly")
            val times = h.getJSONArray("time")
            val eta = now / 1000 + sample.seconds
            val hour = (0 until times.length()).minBy { kotlin.math.abs(times.getLong(it) - eta) }
            fun measurement(name: String) = h.getJSONArray(name).optDouble(hour)
            Forecast(sample, hazard(h.getJSONArray("weather_code").optInt(hour, -1),
                measurement("visibility"), measurement("wind_speed_10m"), measurement("wind_gusts_10m")))
        }
    }

    suspend fun monitor() {
        while (currentCoroutineContext().isActive) {
            delay(2_000)
            val n = NavRepo.nav.value
            val now = System.currentTimeMillis()
            if (n == null || n.arrived || n.error != null || GuidanceSignal.weak.value) {
                ahead.value = null
                continue
            }
            if (now >= refreshAt && GuidanceSignal.online.value) {
                val points = samples(n)
                refreshAt = now + 60_000
                if (points.isNotEmpty()) {
                    val request = generation
                    val result = withContext(Dispatchers.IO) { runCatching { fetch(points, now) }.getOrNull() }
                    if (request != generation) continue
                    if (result != null) {
                        forecasts = result
                        fetched = now
                        refreshAt = now + 10 * 60_000
                    }
                    continue
                }
            }
            val upcoming = forecasts.filter { it.sample.remaining < n.remainM }
            val first = upcoming.firstOrNull { it.kind != null }
            if (first == null || now - fetched > 20 * 60_000) {
                ahead.value = null
                continue
            }
            val kind = first.kind ?: continue
            val route = n.route ?: continue
            val timeLeft = route.timing.remaining(route.meters - n.remainM)
            if (timeLeft <= 0.0) {
                ahead.value = null
                continue
            }
            fun minutesTo(point: Sample): Int {
                val after = route.timing.remaining(route.meters - point.remaining)
                return ((1 - after / timeLeft) * n.remainSec / 60).roundToInt().coerceAtLeast(1)
            }
            val minutes = minutesTo(first.sample)
            val last = upcoming.dropWhile { it != first }.takeWhile { it.kind == kind }.last()
            val duration = minutesTo(last.sample) - minutes
            ahead.value = Alert(kind, minutes, duration)
            if (minutes <= 15 && n.toNextM > 500 && !DriveState.alertsMuted.value && spoken.add(kind)) {
                NavRepo.say("$kind forecast ahead in about $minutes minutes")
            }
        }
    }
}
