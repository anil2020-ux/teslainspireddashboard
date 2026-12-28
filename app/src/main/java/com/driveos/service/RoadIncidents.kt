package com.driveos.service

import com.driveos.data.Fix
import com.driveos.data.RoadSign
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.cos
import kotlin.math.hypot

/** Map annotations only. These points never enter the routable road or snapping data. */
object RoadIncidents {
    const val WORK = "roadwork"
    const val CLOSED = "closed"

    val signs = kotlinx.coroutines.flow.MutableStateFlow<List<RoadSign>>(emptyList())
    @Volatile private var live = emptyList<RoadSign>()
    private var requested = 0L
    private var fetching = false

    fun update(f: Fix, key: String, scope: kotlinx.coroutines.CoroutineScope) {
        val now = System.currentTimeMillis()
        if (key.isBlank()) live = emptyList()
        else if (!fetching && now - requested >= 60_000) {
            requested = now
            fetching = true
            scope.launch {
                try {
                    live = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { fetch(f, key) }.getOrDefault(emptyList())
                    }
                } finally { fetching = false }
            }
        }
        val n = NavRepo.nav.value
        val r = n?.route
        val onRoute = if (r == null) emptyList() else r.jams.mapNotNull { section ->
            val kind = section.incident ?: return@mapNotNull null
            if (section.to < r.meters - n.remainM) return@mapNotNull null
            val i = r.along.binarySearch(section.from).let { if (it < 0) -it - 1 else it }.coerceAtMost(r.along.lastIndex)
            RoadSign(r.lats[i], r.lons[i], kind)
        }
        signs.value = nearby(f, onRoute + live + SpeedLimitRepo.incidentSigns.value)
    }

    fun fetch(f: Fix, key: String): List<RoadSign> {
        val dy = 2500.0 / 110540
        val dx = 2500.0 / (111320 * cos(Math.toRadians(f.lat)).coerceAtLeast(0.01))
        val bbox = "${f.lon-dx},${f.lat-dy},${f.lon+dx},${f.lat+dy}"
        val fields = URLEncoder.encode("{incidents{type,geometry{type,coordinates},properties{iconCategory,timeValidity}}}", "UTF-8")
        val url = "https://api.tomtom.com/traffic/services/5/incidentDetails?bbox=$bbox&fields=$fields" +
            "&categoryFilter=8,9&timeValidityFilter=present&key=" + URLEncoder.encode(key, "UTF-8")
        return parse(JSONObject(NavRepo.get(url, 9000)), f)
    }

    internal fun parse(body: JSONObject, f: Fix): List<RoadSign> {
        val incidents = body.optJSONArray("incidents") ?: return emptyList()
        return (0 until incidents.length()).mapNotNull { i ->
            val item = incidents.optJSONObject(i) ?: return@mapNotNull null
            val properties = item.optJSONObject("properties") ?: return@mapNotNull null
            if (properties.optString("timeValidity", "present") != "present") return@mapNotNull null
            val kind = when (properties.optInt("iconCategory")) {
                8 -> CLOSED
                9 -> WORK
                else -> return@mapNotNull null
            }
            val geometry = item.optJSONObject("geometry") ?: return@mapNotNull null
            val coordinates = geometry.optJSONArray("coordinates") ?: return@mapNotNull null
            val points = if (geometry.optString("type") == "Point") JSONArray().put(coordinates) else coordinates
            (0 until points.length()).mapNotNull { j ->
                val pair = points.optJSONArray(j) ?: return@mapNotNull null
                val lat = pair.optDouble(1)
                val lon = pair.optDouble(0)
                if (lat in -90.0..90.0 && lon in -180.0..180.0) RoadSign(lat, lon, kind) else null
            }.minByOrNull { distance(it, f.lat, f.lon) }
        }
    }

    private fun distance(sign: RoadSign, lat: Double, lon: Double) =
        hypot((sign.lat - lat) * 110540, (sign.lon - lon) * 111320 * cos(Math.toRadians(lat)))

    fun nearby(f: Fix, reports: List<RoadSign>): List<RoadSign> {
        val shown = mutableListOf<RoadSign>()
        reports.filter { distance(it, f.lat, f.lon) <= 1500 }
            .sortedWith(compareBy<RoadSign> { it.kind != CLOSED }.thenBy { distance(it, f.lat, f.lon) })
            .forEach { sign ->
                if (shown.size < 12 && shown.none { distance(it, sign.lat, sign.lon) < 65 }) shown += sign
            }
        return shown
    }
}

/** Sound only for a report near the upcoming route, once per location and kind. */
internal class IncidentWarnings {
    private val sounded = mutableListOf<Pair<RoadSign, Long>>()

    fun check(n: NavState?, signs: List<RoadSign>, now: Long): Boolean {
        val route = n?.route ?: return false
        if (n.arrived || signs.isEmpty()) return false
        sounded.removeAll { now - it.second > 15 * 60_000L }
        val at = route.meters - n.remainM
        for (sign in signs) {
            val scale = 111320 * cos(Math.toRadians(sign.lat))
            if (sounded.any { (old, _) -> old.kind == sign.kind &&
                    hypot((old.lat - sign.lat) * 110540, (old.lon - sign.lon) * scale) < 180 }) continue
            if (route.distanceToReport(sign, at, 850.0) != null) {
                sounded += sign to now
                return true
            }
        }
        return false
    }
}

/** Project onto the upcoming polyline, including long segments between sparse vertices. */
internal fun Route.distanceToReport(
    sign: RoadSign, at: Double, horizon: Double, tolerance: Double = 25.0, minimum: Double = 10.0,
): Double? {
    val route = this
    val scale = 111320 * cos(Math.toRadians(sign.lat))
    val start = route.along.binarySearch(at).let { if (it < 0) -it - 2 else it }.coerceAtLeast(0)
    for (i in start until route.along.lastIndex) {
        if (route.along[i] > at + horizon) break
        val x = (route.lons[i] - sign.lon) * scale
        val y = (route.lats[i] - sign.lat) * 110540
        val dx = (route.lons[i+1] - route.lons[i]) * scale
        val dy = (route.lats[i+1] - route.lats[i]) * 110540
        val t = (-(x * dx + y * dy) / (dx * dx + dy * dy).coerceAtLeast(0.01)).coerceIn(0.0, 1.0)
        val ahead = route.along[i] + t * (route.along[i+1] - route.along[i]) - at
        if (ahead in minimum..horizon && hypot(x + dx * t, y + dy * t) <= tolerance) return ahead
    }
    return null
}

internal fun List<Route>.detour(closures: List<RoadSign>, allowTolls: Boolean): Route? =
    filter { r -> (allowTolls || !r.toll) && r.jams.none { it.incident == RoadIncidents.CLOSED } }
        .filter { r -> closures.none { r.distanceToReport(it, 0.0, r.meters, minimum = 0.0) != null } }
        .minByOrNull { it.seconds }
