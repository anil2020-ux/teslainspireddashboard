package com.driveos.service

import com.driveos.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

/** Something easy to spot by the next turn. [cue] reads "Toward H-E-B" or "At the traffic light". */
data class Landmark(val name: String, val cue: String, val lat: Double, val lon: Double, val light: Boolean)

/** Marks a place the driver can actually see, so "right" or "left" never has to be worked out. */
object Landmarks {
    val current = MutableStateFlow<Landmark?>(null)
    private var turn = ""
    private var retryAt = 0L

    /** Called with each GPS reading, on the main thread. */
    fun update(scope: CoroutineScope) {
        val n = NavRepo.nav.value
        val r = n?.route
        val step = r?.steps?.getOrNull(n.stepIndex)
        if (!Prefs.settings.value.landmarks || r == null || step == null || n.arrived || step.leaving ||
            step.turn == Turn.STRAIGHT || step.turn == Turn.ARRIVE || n.toNextM > 600
        ) { turn = ""; current.value = null; return }
        val i = r.along.indexOfFirst { it >= step.at - 1 }
        if (i < 0) return
        val lat = r.lats[i]; val lon = r.lons[i]
        val key = "%.4f,%.4f".format(lat, lon)
        val now = System.currentTimeMillis()
        if (key == turn && (retryAt == 0L || now < retryAt)) return
        turn = key; retryAt = 0L; current.value = null
        // The road you leave by, a little past the corner
        val j = r.along.indexOfFirst { it >= step.at + 40 }.let { if (it < 0) r.lats.lastIndex else it }
        val out = bearing(lat, lon, r.lats[j], r.lons[j])
        scope.launch {
            val found = withContext(Dispatchers.IO) { runCatching { find(lat, lon, out) } }
            if (turn != key) return@launch
            found.onSuccess { current.value = it }.onFailure { retryAt = System.currentTimeMillis() + 8_000 }
        }
    }

    private fun bearing(lat: Double, lon: Double, toLat: Double, toLon: Double) =
        Math.toDegrees(atan2((toLon - lon) * cos(Math.toRadians(lat)), toLat - lat))

    private fun find(lat: Double, lon: Double, out: Double): Landmark? {
        val at = "(around:110,$lat,$lon)"
        val q = "[out:json][timeout:8];(node[highway=traffic_signals](around:35,$lat,$lon);" +
            "nwr[amenity~\"^(fuel|fast_food|bank|pharmacy|place_of_worship|school)$\"][name]$at;" +
            "nwr[shop~\"^(supermarket|department_store|convenience)$\"][name]$at;" +
            "nwr[man_made=water_tower]$at;);out center 40;"
        val list = JSONObject(NavRepo.get("https://overpass-api.de/api/interpreter?data=" + URLEncoder.encode(q, "UTF-8"), 9_000))
            .getJSONArray("elements")
        var best: Landmark? = null
        var bestScore = 0.0
        for (n in 0 until list.length()) {
            val e = list.getJSONObject(n)
            val t = e.optJSONObject("tags") ?: continue
            val spot = e.optJSONObject("center") ?: e
            val la = spot.optDouble("lat"); val lo = spot.optDouble("lon")
            if (la.isNaN() || lo.isNaN()) continue
            val far = hypot((la - lat) * 110_540.0, (lo - lon) * 111_320.0 * cos(Math.toRadians(lat)))
            val light = t.optString("highway") == "traffic_signals"
            // Big signs and tall things are easiest to pick out, then the light itself
            val worth = when {
                t.optString("man_made") == "water_tower" -> 100.0
                t.optString("shop") in listOf("supermarket", "department_store") -> 95.0
                t.optString("amenity") == "fuel" -> 90.0
                light -> 80.0
                t.has("brand") -> 75.0
                else -> 40.0
            } - far / 4
            if (worth <= bestScore) continue
            val name = if (light) "traffic light" else t.optString("brand").ifBlank { t.optString("name") }
            if (name.isBlank() || name.length > 26) continue
            val off = abs((bearing(lat, lon, la, lo) - out + 540) % 360 - 180)
            val cue = when {
                light -> "At the traffic light"
                far < 30 || off in 60.0..120.0 -> "At $name"
                off < 60 -> "Toward $name"
                else -> "Away from $name"
            }
            best = Landmark(name, cue, la, lo, light); bestScore = worth
        }
        return best
    }
}
