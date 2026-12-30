package com.driveos.service

import com.driveos.data.DriveState
import com.driveos.data.Fix
import com.driveos.data.Prefs
import com.driveos.data.RoadSign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Speed limits from OpenStreetMap (maxspeed tags) through the Overpass API.
 * Downloads all roads within ~1.2 km at once, then matches the car to the nearest road on the unit.
 * Refetches only after driving ~700 m from the last download, so the public server isn't hammered.
 */
object SpeedLimitRepo {
    private class Way(val id: Long, val name: String?, val mph: Int?, val oneway: Boolean, val pts: DoubleArray)

    /** A road whose lane count the map knows. [backward] is how many of them run against the line. */
    class LaneRoad(val pts: DoubleArray, val lanes: Int, val backward: Int, val oneway: Boolean)
    val laneRoads = kotlinx.coroutines.flow.MutableStateFlow<List<LaneRoad>>(emptyList())

    @Volatile private var schoolRoads: Set<Long> = emptySet()
    val incidentSigns = kotlinx.coroutines.flow.MutableStateFlow<List<RoadSign>>(emptyList())
    val schoolZone = kotlinx.coroutines.flow.MutableStateFlow(false)

    private const val ENDPOINT = "https://overpass-api.de/api/interpreter"
    private const val RADIUS_M = 1200
    private const val REFETCH_M = 700.0
    private const val MATCH_M = 30.0

    @Volatile private var ways: List<Way> = emptyList()
    @Volatile private var fetching = false
    private var centerLat = 0.0
    private var centerLon = 0.0
    private var fetchedAt = 0L
    private var failedAt = 0L
    private var currentId: Long? = null

    // TomTom fills in roads where the free map has no limit
    private class Backup(val wayId: Long?, val mph: Int, val lat: Double, val lon: Double)
    @Volatile private var backup: Backup? = null
    @Volatile private var asking = false
    private var askedAt = 0L

    /** Every stretch of the loaded roads: id, both ends, and whether it is one way. */
    fun forEachSegment(use: (Long, Double, Double, Double, Double, Boolean) -> Unit) {
        for (w in ways) {
            var i = 0
            while (i + 3 < w.pts.size) {
                use(w.id, w.pts[i], w.pts[i + 1], w.pts[i + 2], w.pts[i + 3], w.oneway)
                i += 2
            }
        }
    }

    /** Whether a road runs under the car, going the way it is heading. */
    fun roadUnder(f: Fix, within: Double = 10.0): Boolean {
        val cosLat = kotlin.math.cos(Math.toRadians(f.lat))
        var found = false
        forEachSegment { _, aLat, aLon, bLat, bLon, oneway ->
            if (found) return@forEachSegment
            val ax = (aLon - f.lon) * cosLat * 111_320.0
            val ay = (aLat - f.lat) * 110_540.0
            val dx = (bLon - aLon) * cosLat * 111_320.0
            val dy = (bLat - aLat) * 110_540.0
            val len2 = dx * dx + dy * dy
            if (len2 == 0.0) return@forEachSegment
            val t = (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            if (kotlin.math.hypot(ax + t * dx, ay + t * dy) > within) return@forEachSegment
            var off = kotlin.math.abs(Math.toDegrees(kotlin.math.atan2(dx, dy)) - f.bearing + 720.0) % 360.0
            if (off > 180) off = 360 - off
            if (!oneway && off > 90) off = 180 - off
            if (off <= 30) found = true
        }
        return found
    }

    fun onFix(f: Fix, scope: CoroutineScope) {
        val now = System.currentTimeMillis()
        if (!fetching && needsFetch(f, now)) {
            fetching = true
            scope.launch(Dispatchers.IO) {
                try {
                    ways = download(f.lat, f.lon)
                    centerLat = f.lat; centerLon = f.lon; fetchedAt = now
                    DriveState.limitStatus.value = "Online · ${ways.size} roads loaded"
                } catch (e: Exception) {
                    failedAt = now
                    DriveState.limitStatus.value = "Can't reach speed limit server"
                } finally {
                    fetching = false
                }
            }
        }
        match(f)
        schoolZone.value = DriveState.wayId.value in schoolRoads
        if (DriveState.speedLimitMph.value == null) askTomTom(f, scope, now)
    }

    private fun askTomTom(f: Fix, scope: CoroutineScope, now: Long) {
        val key = Prefs.settings.value.tomtomKey.trim()
        if (key.isEmpty() || asking || now - askedAt < 10_000 || f.speedMps < 2f) return
        asking = true
        askedAt = now
        val wayId = currentId
        scope.launch(Dispatchers.IO) {
            try {
                var url = "https://api.tomtom.com/search/2/reverseGeocode/${f.lat},${f.lon}.json?returnSpeedLimit=true&radius=30&key=" +
                    URLEncoder.encode(key, "UTF-8")
                if (f.hasBearing) url += "&heading=${f.bearing.roundToInt()}"
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 8_000
                conn.readTimeout = 8_000
                val body = try { conn.inputStream.bufferedReader().use { it.readText() } } finally { conn.disconnect() }
                val raw = JSONObject(body).getJSONArray("addresses").optJSONObject(0)
                    ?.optJSONObject("address")?.optString("speedLimit")
                parseMph(raw)?.let { backup = Backup(wayId, it, f.lat, f.lon) }
            } catch (_: Exception) {
                // no limit from TomTom either; try again further on
            } finally {
                asking = false
            }
        }
    }

    private fun needsFetch(f: Fix, now: Long): Boolean {
        if (now - failedAt < 60_000) return false
        if (ways.isEmpty()) return true
        if (now - fetchedAt > 30 * 60_000) return true
        return meters(f.lat, f.lon, centerLat, centerLon) > REFETCH_M
    }

    private fun download(lat: Double, lon: Double): List<Way> {
        val q = "[out:json][timeout:20];" +
            "way(around:$RADIUS_M,$lat,$lon)[\"highway\"~\"^(motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|service|motorway_link|trunk_link|primary_link|secondary_link|tertiary_link)$\"]->.r;" +
            // The roads, then the stop signs and lights that sit on them
            ".r out geom;(node(w.r)[\"highway\"~\"^(stop|traffic_signals)$\"];node(w.r)[\"railway\"=\"level_crossing\"];);out body;" +
            """way(around:$RADIUS_M,$lat,$lon)["highway"="construction"]["construction"!~"^(footway|cycleway|path|steps)$"];out geom;"""
        val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 25_000
            setRequestProperty("User-Agent", "DriveOS/0.1 (personal car head unit)")
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        try {
            conn.outputStream.use { it.write(("data=" + URLEncoder.encode(q, "UTF-8")).toByteArray()) }
            if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val els = JSONObject(body).getJSONArray("elements")
            val out = ArrayList<Way>(els.length())
            val signs = ArrayList<RoadSign>()
            val incidents = mutableListOf<RoadSign>()
            val schools = mutableSetOf<Long>()
            val marked = ArrayList<LaneRoad>()
            for (i in 0 until els.length()) {
                val e = els.getJSONObject(i)
                if (e.optString("type") == "node") {
                    val tags = e.optJSONObject("tags")
                    val kind = when { tags?.optString("railway") == "level_crossing" -> "crossing"; tags?.optString("highway") == "stop" -> "stop"; else -> "light" }
                    signs += RoadSign(e.getDouble("lat"), e.getDouble("lon"), kind)
                    continue
                }
                if (e.optString("type") != "way") continue
                val geom = e.optJSONArray("geometry") ?: continue
                val tags = e.optJSONObject("tags")
                val building = tags?.optString("highway") == "construction"
                val closed = tags?.optString("access") == "no" || tags?.optString("motor_vehicle") == "no"
                if (building || tags?.optString("construction") == "yes" || tags?.optString("closed") == "yes") {
                    val kind = if (closed || tags?.optString("closed") == "yes") RoadIncidents.CLOSED else RoadIncidents.WORK
                    (0 until geom.length()).map { geom.getJSONObject(it) }
                        .minByOrNull { meters(lat, lon, it.getDouble("lat"), it.getDouble("lon")) }
                        ?.let { incidents += RoadSign(it.getDouble("lat"), it.getDouble("lon"), kind) }
                    if (building) continue
                }
                // Read zone metadata from the existing way download, independent of road matching.
                if (tags != null && (tags.optString("school_zone") in setOf("yes", "designated") ||
                    tags.has("maxspeed:school") && tags.optString("maxspeed:school") != "no" ||
                    listOf("zone:traffic", "zone:maxspeed", "maxspeed:type", "maxspeed:conditional", "source:maxspeed")
                        .any { tags.optString(it).contains("school", ignoreCase = true) })) {
                    schools += e.getLong("id")
                }
                val pts = DoubleArray(geom.length() * 2)
                for (j in 0 until geom.length()) {
                    val p = geom.getJSONObject(j)
                    pts[j * 2] = p.getDouble("lat"); pts[j * 2 + 1] = p.getDouble("lon")
                }
                val lanes = tags?.optString("lanes")?.toIntOrNull()
                if (lanes != null && lanes in 2..8) {
                    val oneway = tags.optString("oneway") == "yes" || tags.optString("highway") == "motorway"
                    val forward = tags.optString("lanes:forward").toIntOrNull()
                    val backward = tags.optString("lanes:backward").toIntOrNull()
                        ?: forward?.let { lanes - it } ?: (lanes / 2)
                    marked += LaneRoad(pts, lanes, if (oneway) 0 else backward.coerceIn(0, lanes), oneway)
                }
                out += Way(
                    id = e.getLong("id"),
                    name = tags?.optString("name")?.takeIf { it.isNotBlank() } ?: tags?.optString("ref")?.takeIf { it.isNotBlank() },
                    mph = parseMph(tags?.optString("maxspeed")),
                    oneway = tags?.optString("oneway") == "yes" || tags?.optString("highway")?.contains("motorway") == true,
                    pts = pts,
                )
            }
            incidentSigns.value = incidents
            schoolRoads = schools
            laneRoads.value = marked
            DriveState.roadSigns.value = signs
            return out
        } finally {
            conn.disconnect()
        }
    }

    /** "45 mph" -> 45, "70" (km/h) -> 45, "none"/"signals" -> null */
    fun parseMph(raw: String?): Int? {
        val t = raw?.trim()?.lowercase() ?: return null
        val num = Regex("^(\\d+(?:\\.\\d+)?)").find(t)?.groupValues?.get(1)?.toDoubleOrNull() ?: return null
        return if (t.contains("mph")) num.roundToInt() else ((num / 1.609344) / 5.0).roundToInt() * 5
    }

    private fun match(f: Fix) {
        val list = ways
        if (list.isEmpty()) { publish(null, backupFor(f, null)); return }
        val cosLat = cos(Math.toRadians(f.lat))
        val useHeading = f.hasBearing && f.speedMps > 3f

        var best: Way? = null
        var bestScore = Double.MAX_VALUE
        var currentScore = Double.MAX_VALUE
        for (w in list) {
            var wayScore = Double.MAX_VALUE
            var i = 0
            while (i + 3 < w.pts.size) {
                val ax = (w.pts[i + 1] - f.lon) * cosLat * 111_320.0
                val ay = (w.pts[i] - f.lat) * 110_540.0
                val bx = (w.pts[i + 3] - f.lon) * cosLat * 111_320.0
                val by = (w.pts[i + 2] - f.lat) * 110_540.0
                val d = distToSegment(ax, ay, bx, by)
                if (d < MATCH_M) {
                    var score = d
                    if (useHeading) {
                        val segBearing = (Math.toDegrees(atan2(bx - ax, by - ay)) + 360) % 360
                        var diff = abs(segBearing - f.bearing) % 360
                        if (diff > 180) diff = 360 - diff
                        if (!w.oneway && diff > 90) diff = 180 - diff
                        if (diff > 50) { i += 2; continue }   // a cross street, not ours
                    }
                    if (score < wayScore) wayScore = score
                }
                i += 2
            }
            if (wayScore < bestScore) { bestScore = wayScore; best = w }
            if (w.id == currentId) currentScore = wayScore
        }
        // Stay on the current road unless another one is clearly closer (stops flicker at junctions)
        if (currentId != null && currentScore < MATCH_M && bestScore > currentScore - 8) {
            best = list.firstOrNull { it.id == currentId }
        }
        val own = best?.let { Prefs.limitOverrides()[it.id] ?: it.mph }
        publish(best, own ?: backupFor(f, best?.id))
    }

    private fun backupFor(f: Fix, wayId: Long?): Int? =
        backup?.takeIf { it.wayId == wayId && meters(f.lat, f.lon, it.lat, it.lon) < 500 }?.mph

    private fun publish(w: Way?, mph: Int?) {
        currentId = w?.id
        DriveState.wayId.value = w?.id
        DriveState.roadName.value = w?.name
        DriveState.speedLimitMph.value = mph
    }

    private fun distToSegment(ax: Double, ay: Double, bx: Double, by: Double): Double {
        val dx = bx - ax; val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
        val px = ax + t * dx; val py = ay + t * dy
        return sqrt(px * px + py * py)
    }

    private fun meters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val x = (lon2 - lon1) * cos(Math.toRadians(lat1)) * 111_320.0
        val y = (lat2 - lat1) * 110_540.0
        return sqrt(x * x + y * y)
    }
}
