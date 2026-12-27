package com.driveos.service

import com.driveos.data.AppSettings
import com.driveos.data.DriveState
import com.driveos.data.Fix
import com.driveos.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class Place(val name: String, val detail: String, val lat: Double, val lon: Double)

enum class Turn { STRAIGHT, LEFT, RIGHT, SLIGHT_LEFT, SLIGHT_RIGHT, UTURN, ROUNDABOUT, ARRIVE }

data class NavStep(val text: String, val turn: Turn, val at: Double)

/** [lats]/[lons] is the line on the map, [along] the meters from the start at each point. */
class Route(val lats: DoubleArray, val lons: DoubleArray, val along: DoubleArray, val steps: List<NavStep>, val seconds: Double, val live: Boolean = false, val delaySec: Int = 0) {
    val meters: Double get() = along.lastOrNull() ?: 0.0
}

data class NavState(
    val dest: Place,
    val route: Route? = null,
    val stepIndex: Int = 0,
    val toNextM: Double = 0.0,
    val remainM: Double = 0.0,
    val remainSec: Double = 0.0,
    val arrived: Boolean = false,
    val error: String? = null,
)

/**
 * Place search (Photon) and turn-by-turn on the DriveOS map.
 * With a TomTom key, routes and arrival times use live traffic. Without one, OSRM on the FOSSGIS server.
 */
object NavRepo {
    val nav = MutableStateFlow<NavState?>(null)

    /** Set by DriveService, speaks a direction. */
    @Volatile var speak: ((String) -> Unit)? = null

    val tomtomStatus = MutableStateFlow("TomTom live traffic, starts with your next route")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var segment = 0
    private var offCount = 0
    private var routing = false
    private var lastRouteAt = 0L
    private val spoken = HashSet<String>()

    // ---- Search ----

    fun search(query: String): List<Place> {
        val f = DriveState.fix.value
        val near = if (f == null) "" else "&lat=${f.lat}&lon=${f.lon}"
        val j = JSONObject(get("https://photon.komoot.io/api/?limit=12&lang=en$near&q=" + URLEncoder.encode(query, "UTF-8")))
        val list = j.getJSONArray("features")
        return (0 until list.length()).map { i ->
            val o = list.getJSONObject(i)
            val p = o.getJSONObject("properties")
            val c = o.getJSONObject("geometry").getJSONArray("coordinates")
            val street = listOf(p.optString("housenumber"), p.optString("street")).filter { it.isNotBlank() }.joinToString(" ")
            val name = p.optString("name").ifBlank { street }.ifBlank { p.optString("city", "Place") }
            val detail = listOf(if (street == name) "" else street, p.optString("city"), p.optString("state")).filter { it.isNotBlank() && it != name }.joinToString(", ")
            Place(name, detail, c.getDouble(1), c.getDouble(0))
        }.distinctBy { it.name + it.detail }
    }

    fun recents(): List<Place> = try {
        val a = JSONArray(Prefs.recentPlaces())
        (0 until a.length()).map { a.getJSONObject(it) }.map { Place(it.getString("n"), it.getString("d"), it.getDouble("a"), it.getDouble("o")) }
    } catch (_: Exception) { emptyList() }

    private fun remember(p: Place) {
        val a = JSONArray()
        (listOf(p) + recents().filter { it.name != p.name || it.detail != p.detail }).take(8).forEach {
            a.put(JSONObject().put("n", it.name).put("d", it.detail).put("a", it.lat).put("o", it.lon))
        }
        Prefs.setRecentPlaces(a.toString())
    }

    // ---- Driving ----

    fun start(p: Place) {
        remember(p)
        nav.value = NavState(p)
        lastRouteAt = 0L
        route(first = true)
    }

    fun stop() { nav.value = null }

    /** [quiet] refreshes traffic on the way without saying anything. */
    private fun route(first: Boolean, quiet: Boolean = false) {
        val dest = nav.value?.dest ?: return
        val f = DriveState.fix.value
        if (f == null) { nav.value = NavState(dest, error = "Waiting for GPS"); return }
        if (routing) return
        routing = true
        lastRouteAt = System.currentTimeMillis()
        scope.launch {
            val result = runCatching { kotlinx.coroutines.withContext(Dispatchers.IO) { best(f, dest) } }
            routing = false
            if (nav.value?.dest != dest) { if (nav.value != null) route(true); return@launch }
            result.onSuccess { r ->
                segment = 0; offCount = 0
                if (!quiet) spoken.clear()
                nav.value = NavState(dest, r, 0, r.steps.firstOrNull()?.at ?: 0.0, r.meters, r.seconds)
                if (!quiet && Prefs.settings.value.voiceNav) speak?.invoke(if (first) "Starting route to ${dest.name}" else "Rerouting")
            }.onFailure {
                if (quiet) return@onFailure
                nav.value = (nav.value ?: NavState(dest)).copy(error = "Can't get a route. Checking again soon.")
            }
        }
    }

    fun onFix(f: Fix) {
        val n = nav.value ?: return
        val now = System.currentTimeMillis()
        val r = n.route
        if (r == null) { if (now - lastRouteAt > 10_000) route(true); return }
        if (n.arrived) return

        // Look near the last position first, then along the whole line
        var hit = nearest(r, f, segment, minOf(segment + 60, r.lats.size - 2))
        if (hit.second > 40) hit = nearest(r, f, 0, r.lats.size - 2)
        val (at, off) = hit
        if (off > 50 && f.speedMps > 2) offCount++ else offCount = 0
        if (offCount >= 4 && now - lastRouteAt > 12_000) { route(false); return }
        if (off > 50) return
        // Fresh traffic every 3 minutes, but not right before a turn
        if (r.live && now - lastRouteAt > 180_000 && n.toNextM > 400) route(first = false, quiet = true)

        val remain = (r.meters - at).coerceAtLeast(0.0)
        val i = r.steps.indexOfFirst { it.at > at + 6 }.let { if (it < 0) r.steps.lastIndex else it }
        val toNext = (r.steps[i].at - at).coerceAtLeast(0.0)
        val arrived = remain < 30
        nav.value = n.copy(stepIndex = i, toNextM = toNext, remainM = remain, remainSec = if (r.meters > 0) r.seconds * remain / r.meters else 0.0, arrived = arrived, error = null)
        if (arrived) {
            say("You have arrived at ${n.dest.name}")
            scope.launch { delay(12_000); if (nav.value?.arrived == true) nav.value = null }
        } else announce(i, r.steps[i], toNext, f.speedMps)
    }

    private fun announce(i: Int, s: NavStep, toNext: Double, mps: Float) {
        val near = max(40.0, mps * 6.0)
        val far = max(300.0, mps * 28.0)
        if (toNext <= near) { if (spoken.add("n$i")) { spoken.add("f$i"); say(s.text) } }
        else if (toNext <= far && toNext > near * 2 && spoken.add("f$i")) say("In ${spokenDistance(toNext)}, ${s.text}")
    }

    private fun say(t: String) { if (Prefs.settings.value.voiceNav) speak?.invoke(t) }

    private fun spokenDistance(m: Double): String {
        if (Prefs.settings.value.metric) return if (m < 950) "${(m / 50).roundToInt() * 50} meters" else "${"%.1f".format(m / 1000)} kilometers"
        val mi = m / 1609.344
        return when {
            mi < 0.19 -> "${(m * 3.281 / 100).roundToInt() * 100} feet"
            mi < 0.37 -> "a quarter mile"
            mi < 0.62 -> "half a mile"
            mi < 1.2 -> "one mile"
            else -> "${mi.roundToInt()} miles"
        }
    }

    fun distanceText(m: Double, s: AppSettings): String = when {
        s.metric -> if (m < 950) "${(m / 10).roundToInt() * 10} m" else "%.1f km".format(m / 1000)
        m < 160 -> "${(m * 3.281 / 50).roundToInt() * 50} ft"
        else -> "%.1f mi".format(m / 1609.344)
    }

    /** Meters along the line at the closest point, and meters away from it. */
    private fun nearest(r: Route, f: Fix, from: Int, to: Int): Pair<Double, Double> {
        val k = cos(Math.toRadians(f.lat)) * 111_320.0
        var best = Double.MAX_VALUE; var at = 0.0
        for (i in from..to) {
            val ax = (r.lons[i] - f.lon) * k; val ay = (r.lats[i] - f.lat) * 110_540.0
            val dx = (r.lons[i + 1] - r.lons[i]) * k; val dy = (r.lats[i + 1] - r.lats[i]) * 110_540.0
            val l2 = dx * dx + dy * dy
            val t = if (l2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / l2).coerceIn(0.0, 1.0)
            val d = sqrt((ax + t * dx) * (ax + t * dx) + (ay + t * dy) * (ay + t * dy))
            if (d < best) { best = d; at = r.along[i] + t * (r.along[i + 1] - r.along[i]); segment = i }
        }
        return at to best
    }

    private fun best(f: Fix, d: Place): Route {
        val key = Prefs.settings.value.tomtomKey.trim()
        if (key.isEmpty()) return fetch(f, d)
        return try {
            fetchTomTom(f, d, key).also { tomtomStatus.value = "TomTom live traffic is on" }
        } catch (e: Exception) {
            tomtomStatus.value = when (e.message) {
                "HTTP 401", "HTTP 403" -> "TomTom didn't accept the key. Check it and try again."
                "HTTP 429" -> "TomTom's free limit is used up for now"
                else -> "Couldn't reach TomTom. Using times without traffic."
            }
            fetch(f, d)
        }
    }

    private fun fetchTomTom(f: Fix, d: Place, key: String): Route {
        val heading = if (f.hasBearing && f.speedMps > 3) "&vehicleHeading=${f.bearing.roundToInt() % 360}" else ""
        val o = JSONObject(get(
            "https://api.tomtom.com/routing/1/calculateRoute/${f.lat},${f.lon}:${d.lat},${d.lon}/json" +
                "?key=${URLEncoder.encode(key, "UTF-8")}&traffic=true&travelMode=car&routeType=fastest&instructionsType=text&language=en-US$heading",
        )).getJSONArray("routes").getJSONObject(0)
        val sum = o.getJSONObject("summary")
        val lat = ArrayList<Double>(); val lon = ArrayList<Double>()
        val legs = o.getJSONArray("legs")
        for (l in 0 until legs.length()) {
            val p = legs.getJSONObject(l).getJSONArray("points")
            for (i in 0 until p.length()) p.getJSONObject(i).let { lat += it.getDouble("latitude"); lon += it.getDouble("longitude") }
        }
        require(lat.size >= 2)
        val along = measure(lat.toDoubleArray(), lon.toDoubleArray())
        val scale = along.last() / sum.getDouble("lengthInMeters").coerceAtLeast(1.0)
        val ins = o.optJSONObject("guidance")?.optJSONArray("instructions") ?: JSONArray()
        val steps = (0 until ins.length()).map { ins.getJSONObject(it) }
            .filter { it.optString("maneuver") !in setOf("DEPART", "FOLLOW", "WAYPOINT_REACHED") }
            .map { i ->
                val m = i.optString("maneuver")
                val turn = when {
                    m.startsWith("ARRIVE") -> Turn.ARRIVE
                    "UTURN" in m -> Turn.UTURN
                    "ROUNDABOUT" in m -> Turn.ROUNDABOUT
                    m == "TURN_LEFT" || m == "SHARP_LEFT" -> Turn.LEFT
                    m == "TURN_RIGHT" || m == "SHARP_RIGHT" -> Turn.RIGHT
                    "LEFT" in m -> Turn.SLIGHT_LEFT
                    "RIGHT" in m || m == "TAKE_EXIT" -> Turn.SLIGHT_RIGHT
                    else -> Turn.STRAIGHT
                }
                val text = if (turn == Turn.ARRIVE) "Arrive at ${d.name}" else i.optString("message").ifBlank { "Continue" }
                NavStep(text, turn, i.optDouble("routeOffsetInMeters", 0.0) * scale)
            }.ifEmpty { listOf(NavStep("Arrive at ${d.name}", Turn.ARRIVE, along.last())) }
        return Route(lat.toDoubleArray(), lon.toDoubleArray(), along, steps, sum.getDouble("travelTimeInSeconds"), true, sum.optInt("trafficDelayInSeconds", 0))
    }

    /** Meters from the start at each point. */
    private fun measure(lat: DoubleArray, lon: DoubleArray): DoubleArray {
        val along = DoubleArray(lat.size)
        for (i in 1 until lat.size) {
            val x = (lon[i] - lon[i - 1]) * cos(Math.toRadians(lat[i])) * 111_320.0
            val y = (lat[i] - lat[i - 1]) * 110_540.0
            along[i] = along[i - 1] + sqrt(x * x + y * y)
        }
        return along
    }

    private fun fetch(f: Fix, d: Place): Route {
        val heading = if (f.hasBearing && f.speedMps > 3) "&bearings=${f.bearing.roundToInt() % 360},60;" else ""
        val base = "https://routing.openstreetmap.de/routed-car/route/v1/driving/${f.lon},${f.lat};${d.lon},${d.lat}?overview=full&geometries=geojson&steps=true"
        val j = JSONObject(try { get(base + heading) } catch (e: Exception) { if (heading.isEmpty()) throw e else get(base) })
        val o = j.getJSONArray("routes").getJSONObject(0)
        val c = o.getJSONObject("geometry").getJSONArray("coordinates")
        val n = c.length()
        require(n >= 2)
        val lat = DoubleArray(n); val lon = DoubleArray(n); val along = DoubleArray(n)
        for (i in 0 until n) {
            lon[i] = c.getJSONArray(i).getDouble(0); lat[i] = c.getJSONArray(i).getDouble(1)
            if (i > 0) {
                val x = (lon[i] - lon[i - 1]) * cos(Math.toRadians(lat[i])) * 111_320.0
                val y = (lat[i] - lat[i - 1]) * 110_540.0
                along[i] = along[i - 1] + sqrt(x * x + y * y)
            }
        }
        val scale = along.last() / o.getDouble("distance").coerceAtLeast(1.0)
        val steps = ArrayList<NavStep>()
        var at = 0.0
        val legs = o.getJSONArray("legs")
        for (l in 0 until legs.length()) {
            val a = legs.getJSONObject(l).getJSONArray("steps")
            for (i in 0 until a.length()) {
                val s = a.getJSONObject(i)
                val m = s.getJSONObject("maneuver")
                if (m.getString("type") != "depart") steps += step(s, m, at * scale, d)
                at += s.getDouble("distance")
            }
        }
        if (steps.isEmpty()) steps += NavStep("Arrive at ${d.name}", Turn.ARRIVE, along.last())
        return Route(lat, lon, along, steps, o.getDouble("duration"))
    }

    private fun step(s: JSONObject, m: JSONObject, at: Double, d: Place): NavStep {
        val road = s.optString("name").ifBlank { s.optString("ref") }
        val onto = if (road.isBlank()) "" else " onto $road"
        val mod = m.optString("modifier")
        val turn = when (mod) {
            "left", "sharp left" -> Turn.LEFT
            "right", "sharp right" -> Turn.RIGHT
            "slight left" -> Turn.SLIGHT_LEFT
            "slight right" -> Turn.SLIGHT_RIGHT
            "uturn" -> Turn.UTURN
            else -> Turn.STRAIGHT
        }
        val side = if ("left" in mod) "left" else "right"
        return when (m.getString("type")) {
            "arrive" -> NavStep("Arrive at ${d.name}", Turn.ARRIVE, at)
            "roundabout", "rotary" -> NavStep("At the roundabout, take exit ${m.optInt("exit", 1)}$onto", Turn.ROUNDABOUT, at)
            "merge" -> NavStep("Merge$onto", turn, at)
            "on ramp" -> NavStep("Take the ramp$onto", turn, at)
            "off ramp" -> NavStep(s.optString("exits").let { if (it.isBlank()) "Take the exit$onto" else "Take exit $it$onto" }, turn, at)
            "fork" -> NavStep(if (turn == Turn.STRAIGHT) "Continue$onto" else "Keep $side$onto", turn, at)
            else -> NavStep(
                when (turn) {
                    Turn.STRAIGHT -> "Continue$onto"
                    Turn.UTURN -> "Make a U-turn$onto"
                    Turn.SLIGHT_LEFT, Turn.SLIGHT_RIGHT -> "Keep $side$onto"
                    else -> "Turn $side$onto"
                }, turn, at,
            )
        }
    }

    private fun get(url: String): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000; readTimeout = 15_000
            setRequestProperty("User-Agent", "DriveOS/0.2 (personal car head unit)")
        }
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }
}
