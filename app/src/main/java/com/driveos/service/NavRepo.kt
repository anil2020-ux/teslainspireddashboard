package com.driveos.service

import com.driveos.data.AppSettings
import com.driveos.data.DriveState
import com.driveos.data.Fix
import com.driveos.data.Prefs
import com.driveos.data.RoadSign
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

/** One lane before a turn: the ways it can go, and [follow], the one to take if this lane is yours. */
data class Lane(val arrows: List<Turn>, val follow: Turn?)

data class NavStep(val text: String, val turn: Turn, val at: Double, val lanes: List<Lane> = emptyList(),
    val exit: String = "", val shield: String = "", val towns: String = "",
    val leaving: Boolean = false)    // an exit ramp off the road you're on

/** A slow stretch of a route, in meters from its start. [heavy] is shown red, otherwise yellow. */
data class Jam(val from: Double, val to: Double, val heavy: Boolean, val delaySec: Int = 0, val incident: String? = null)

/** Red for a bad stretch. When the whole drive is red, the stretches causing it are red too, not yellow. */
fun Route.red(jam: Jam): Boolean = jam.heavy || jam.delaySec >= 180 ||
    (delaySec >= 600 || delaySec >= seconds * 0.3) && jam.delaySec >= delaySec * 0.25

/** [lats]/[lons] is the line on the map, [along] the meters from the start at each point. */
/** [tolls] are the stretches that cost money, in meters from the start. */
class Route(val lats: DoubleArray, val lons: DoubleArray, val along: DoubleArray, val steps: List<NavStep>, val seconds: Double, val live: Boolean = false, val delaySec: Int = 0, val tolls: List<ClosedFloatingPointRange<Double>> = emptyList(), val jams: List<Jam> = emptyList(),
    internal val times: List<Pair<Double, Double>> = emptyList(), val offline: Boolean = false) {
    internal val timing = RouteTiming(along.lastOrNull() ?: 0.0, seconds, times)
    val meters: Double get() = along.lastOrNull() ?: 0.0
    val toll: Boolean get() = tolls.isNotEmpty()

    /** The road most of the drive is on, to tell the choices apart. */
    val via: String? by lazy {
        steps.zipWithNext().mapNotNull { (a, b) ->
            Regex("(?: onto | on | for )(.+)$").find(a.text)?.let { it.groupValues[1] to b.at - a.at }
        }.groupBy({ it.first }, { it.second }).maxByOrNull { it.value.sum() }?.key
    }
}

/** Routes to look at before setting off. */
data class Preview(val dest: Place, val options: List<Route> = emptyList(), val selected: Int = 0, val error: String? = null)

/** A quicker way found while driving. Nothing changes until the driver says so. */
data class Faster(val route: Route, val savesSec: Double)

data class Continuation(val destination: Place, val route: Route)
data class JamAhead(val meters: Double, val delaySec: Int, val routeTotal: Boolean) {
    val delay: String get() = when {
        delaySec <= 0 -> "Delay unknown"
        delaySec < 60 -> "$delaySec seconds"
        else -> "${(delaySec / 60.0).roundToInt()} min"
    }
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
    val allowTolls: Boolean = false,
    val continuation: Continuation? = null,
    val jam: JamAhead? = null,
    val parking: Boolean = false,
    val closureM: Double? = null,
    val closureNote: String = "",
)

/**
 * Place search (TomTom, or Photon without a key) and turn-by-turn on the DriveOS map.
 * With a TomTom key, routes and arrival times use live traffic. Without one, OSRM on the FOSSGIS server.
 */
object NavRepo {
    val nav = MutableStateFlow<NavState?>(null)
    val preview = MutableStateFlow<Preview?>(null)
    val faster = MutableStateFlow<Faster?>(null)
    /** The add or edit stop choices are open. */
    val stopMenu = MutableStateFlow(false)
    /** The next place picked in search becomes a stop on the way, not a new destination. */
    val pickingStop = MutableStateFlow(false)
    /** Counts changes of route made by the driver, so an answer for an old one is thrown away. */
    private var generation = 0
    private var checking = false
    private var retryClosureAt = 0L
    private var keptUntil = 0L

    /** Set by DriveService, speaks a direction. */
    @Volatile var speak: ((String) -> Unit)? = null

    val tomtomStatus = MutableStateFlow("TomTom live traffic, starts with your next route")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var eta = DriveEta()
    private var segment = 0
    private var offCount = 0
    private val drift = ParallelDrift()
    private var departureEpoch = 0L
    private var evidenceTime = -1L

    internal fun preferRoute(f: Fix, offset: Double, bearing: Float) =
        drift.preferRoute(f, offset, bearing.toDouble())

    private fun clearDeparture() {
        if (offCount > 0) departureEpoch++
        offCount = 0
    }
    private var routing = false
    private var lastRouteAt = 0L
    private val warnedJams = mutableListOf<Pair<Double, Double>>()
    private val spoken = HashSet<String>()

    // ---- Search ----

    /** How far "nearby" reaches, about 50 miles. */
    private const val NEARBY_M = 80_000

    private val nearWords = Regex("\\b(near ?me|near ?by|closest|nearest|around me|around here)\\b", RegexOption.IGNORE_CASE)

    /** Words that mean a kind of place, not a name. */
    private val categories = mapOf(
        "gas" to "petrol station", "gas station" to "petrol station", "gas stations" to "petrol station",
        "food" to "restaurant", "restaurant" to "restaurant", "restaurants" to "restaurant",
        "coffee" to "cafe", "coffee shop" to "cafe", "parking" to "parking", "hospital" to "hospital",
        "pharmacy" to "pharmacy", "grocery" to "supermarket", "grocery store" to "supermarket",
        "hotel" to "hotel", "atm" to "atm", "charging station" to "electric vehicle station",
    )

    /**
     * Places around the car come first, nearest at the top, with a few faraway matches at the end.
     * TomTom knows far more businesses and addresses. Photon fills in without a key, or if TomTom fails.
     */
    fun search(query: String): List<Place> {
        if (OfflineAreas.online()) {
            // An exact street address goes on top of whatever the map search knows
            val exact = AddressLookup.find(query)
            val found = runCatching { onlineSearch(query) }.getOrDefault(emptyList())
            val all = (exact + found).distinctBy { it.name + it.detail }
            if (all.isNotEmpty()) return all
        }
        return nearestFirst(OfflineAreas.search(query)).take(12)
    }

    private fun onlineSearch(query: String): List<Place> {
        val words = query.replace(nearWords, " ").trim().replace(Regex("\\s+"), " ").ifEmpty { query.trim() }
        val key = Prefs.settings.value.tomtomKey.trim()
        if (key.isEmpty()) return nearestFirst(photon(words))
        val category = categories[words.lowercase()]
        val near = if (DriveState.fix.value == null) emptyList()
        else runCatching { tomtomSearch(category ?: words, key, category != null, NEARBY_M) }.getOrDefault(emptyList())
        // "Gas" means gas around here, never one in another state
        if (category != null && near.isNotEmpty()) return nearestFirst(near)
        val wide = runCatching { tomtomSearch(words, key) }.getOrDefault(emptyList())
        if (near.isEmpty() && wide.isEmpty()) return nearestFirst(photon(words))
        val close = nearestFirst(near).take(9)
        val far = wide.filter { w -> close.none { it.name == w.name && it.detail == w.detail } }.take(if (close.isEmpty()) 12 else 3)
        return close + nearestFirst(far)
    }

    private fun nearestFirst(list: List<Place>): List<Place> {
        val f = DriveState.fix.value ?: return list
        val d = FloatArray(1)
        return list.sortedBy { android.location.Location.distanceBetween(f.lat, f.lon, it.lat, it.lon, d); d[0] }
    }

    private fun tomtomSearch(query: String, key: String, category: Boolean = false, radiusM: Int? = null): List<Place> {
        val f = DriveState.fix.value
        val near = if (f == null) "" else "&lat=${f.lat}&lon=${f.lon}" + (radiusM?.let { "&radius=$it" } ?: "")
        val words = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        val kind = if (category) "categorySearch" else "search"
        val j = JSONObject(get("https://api.tomtom.com/search/2/$kind/$words.json?limit=12&typeahead=true&language=en-US$near&key=$key"))
        val list = j.getJSONArray("results")
        return (0 until list.length()).map { i ->
            val o = list.getJSONObject(i)
            val a = o.optJSONObject("address")
            val full = a?.optString("freeformAddress").orEmpty()
            val street = listOf(a?.optString("streetNumber").orEmpty(), a?.optString("streetName").orEmpty()).filter { it.isNotBlank() }.joinToString(" ")
            val name = o.optJSONObject("poi")?.optString("name").orEmpty().ifBlank { street }.ifBlank { full }.ifBlank { "Place" }
            // Don't say the street twice when it is already the name
            val detail = if (name == street) full.removePrefix(street).trimStart(',', ' ') else if (name == full) "" else full
            val at = o.getJSONObject("position")
            Place(name, detail, at.getDouble("lat"), at.getDouble("lon"))
        }.distinctBy { it.name + it.detail }
    }

    private fun photon(query: String): List<Place> {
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

    fun clearRecents() { Prefs.setRecentPlaces("[]") }

    /** Takes one place out of the history. */
    fun forget(p: Place) = saveRecents(recents().filter { it.name != p.name || it.detail != p.detail })

    private fun remember(p: Place) {
        saveRecents((listOf(p) + recents().filter { it.name != p.name || it.detail != p.detail }).take(8))
    }

    private fun saveRecents(list: List<Place>) {
        val a = JSONArray()
        list.forEach {
            a.put(JSONObject().put("n", it.name).put("d", it.detail).put("a", it.lat).put("o", it.lon))
        }
        Prefs.setRecentPlaces(a.toString())
    }

    // ---- Driving ----

    /** Shows the ways there. Driving starts with [go]. */
    fun start(p: Place) {
        remember(p)
        faster.value = null
        preview.value = Preview(p)
        scope.launch {
            while (preview.value?.dest == p && preview.value?.options.isNullOrEmpty()) {
                val f = DriveState.fix.value
                if (f == null) preview.value = Preview(p, error = "Waiting for GPS")
                else {
                    val result = runCatching { kotlinx.coroutines.withContext(Dispatchers.IO) { options(f, p, Prefs.settings.value.useTolls) } }
                    if (preview.value?.dest != p) return@launch
                    result.onSuccess { preview.value = Preview(p, it) }
                        .onFailure { preview.value = Preview(p, error = if (OfflineAreas.online()) "Can't get a route. Trying again." else "No offline route. Both points need connected roads in one saved area.") }
                }
                if (preview.value?.options.isNullOrEmpty()) delay(5000)
            }
        }
    }

    fun choose(i: Int) { preview.value = preview.value?.let { if (i in it.options.indices) it.copy(selected = i) else it } }

    fun cancel() { preview.value = null }

    /** Sets off on the route picked in the preview. */
    fun go() {
        val p = preview.value ?: return
        val r = p.options.getOrNull(p.selected) ?: return
        preview.value = null
        keptUntil = 0L
        lastRouteAt = System.currentTimeMillis()
        warnedJams.clear()
        faster.value = null
        use(p.dest, r, Prefs.settings.value.useTolls || r.toll, null, false)
        spoken.clear()
        if (Prefs.settings.value.briefing && (DriveState.fix.value?.speedMps ?: 0f) <= 1f) {
            DriveMoments.departure.value = p.dest
            val started = generation
            scope.launch {
                delay(10_000)
                if (generation == started || DriveMoments.departure.value === p.dest) DriveMoments.departure.value = null
            }
        }
        say("Starting route to ${p.dest.name}" + if (r.toll) ". This route has a toll road" else "")
    }

    // Prepare both legs before replacing guidance. A failed request leaves the current drive intact.
    suspend fun addStop(expected: NavState, place: Place, parking: Boolean): Boolean {
        val f = DriveState.fix.value ?: return false
        val asked = generation
        if (expected.route !== nav.value?.route) return false
        // Changing a stop keeps the place you were really going to
        val end = expected.continuation?.destination ?: expected.dest
        val legs = kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching {
                val first = options(f, place, expected.allowTolls).first()
                val atStop = f.copy(lat = place.lat, lon = place.lon, speedMps = 0f, hasBearing = false)
                val next = if (parking) null else Continuation(end, options(atStop, end, expected.allowTolls).first())
                first to next
            }.getOrNull()
        } ?: return false
        if (generation != asked || nav.value?.arrived != false || preview.value != null) return false
        faster.value = null
        spoken.clear()
        lastRouteAt = System.currentTimeMillis()
        use(place, legs.first, expected.allowTolls, legs.second, parking)
        stopMenu.value = false
        if (!parking) remember(place)
        say(if (parking) "Routing to ${place.name}" else "Stopping at ${place.name}, then continuing to ${end.name}")
        return true
    }

    fun skipStop() {
        stopMenu.value = false
        continueDrive()
        reroute()
    }

    private fun continueDrive() {
        val n = nav.value ?: return
        val next = n.continuation ?: return
        faster.value = null
        spoken.clear()
        lastRouteAt = System.currentTimeMillis()
        use(next.destination, next.route, n.allowTolls, null, false)
        say("Continuing to ${next.destination.name}")
    }

    fun stop() { DriveMoments.departure.value = null; RouteWeather.reset(); generation++; nav.value = null; faster.value = null; stopMenu.value = false; pickingStop.value = false }

    fun switchToFaster() {
        val n = nav.value ?: return
        val f = faster.value ?: return
        faster.value = null
        spoken.clear()
        lastRouteAt = System.currentTimeMillis()
        use(n.dest, f.route, n.allowTolls || f.route.toll)
    }

    fun keepRoute() { faster.value = null; keptUntil = System.currentTimeMillis() + 5 * 60_000 }

    private fun use(
        dest: Place, r: Route, allowTolls: Boolean,
        next: Continuation? = nav.value?.continuation,
        parking: Boolean = nav.value?.parking == true,
        refresh: Boolean = false,
    ) {
        generation++
        if (!refresh) { RouteWeather.reset(); eta = DriveEta(); retryClosureAt = 0L }
        segment = 0
        clearDeparture()
        drift.reset()
        evidenceTime = -1L
        val fix = DriveState.fix.value
        val initial = if (fix == null) r.seconds else eta.estimate(r.timing, 0.0, fix.time, fix.speedMps, fix.accuracy)
        nav.value = NavState(dest, r, 0, r.steps.firstOrNull()?.at ?: 0.0, r.meters, initial, allowTolls = allowTolls, continuation = next, parking = parking)
    }

    /** The driver has left the line: find a new way from here. */
    private fun reroute(automatic: Boolean = false) {
        val n = nav.value ?: return
        val f = DriveState.fix.value ?: return
        if (routing) return
        val departure = departureEpoch
        routing = true
        lastRouteAt = System.currentTimeMillis()
        val asked = generation
        scope.launch {
            val result = runCatching { kotlinx.coroutines.withContext(Dispatchers.IO) { options(f, n.dest, n.allowTolls).first() } }
            routing = false
            if (asked != generation || (automatic && departure != departureEpoch)) return@launch
            result.onSuccess { r ->
                faster.value = null
                spoken.clear()
                use(n.dest, r, n.allowTolls)
                say("Rerouting" + if (r.toll && !n.allowTolls) ". This route has a toll road" else "")
            }.onFailure {
                nav.value = nav.value?.copy(error = "Can't get a new route. Trying again.")
            }
        }
    }

    /** A known blockage takes priority over the normal three-minute savings threshold. */
    fun checkClosures(fix: Fix, signs: List<RoadSign>, automatic: Boolean) {
        val n = nav.value ?: return
        val route = n.route ?: return
        if (n.arrived || fix.accuracy > 35f) return
        val closures = signs.filter { it.kind == RoadIncidents.CLOSED }
        val at = route.meters - n.remainM
        val distance = closures.mapNotNull { route.distanceToReport(it, at, 1500.0, tolerance = 12.0) }.minOrNull()
        if (distance == null) {
            if (n.closureM != null) nav.value = n.copy(closureM = null, closureNote = "")
            return
        }
        val now = System.currentTimeMillis()
        val request = automatic && GuidanceSignal.online.value && !GuidanceSignal.weak.value && !routing && !checking && now >= retryClosureAt && preview.value == null
        val note = when {
            !automatic || !GuidanceSignal.online.value -> "Follow posted detours"
            request || routing -> "Checking alternatives"
            else -> n.closureNote.ifEmpty { "Checking alternatives" }
        }
        nav.value = n.copy(closureM = distance, closureNote = note)
        faster.value = null
        if (!request) return
        routing = true
        retryClosureAt = now + 60_000
        lastRouteAt = now
        val asked = generation
        scope.launch {
            val alternative = runCatching {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    options(fix, n.dest, n.allowTolls).detour(closures, n.allowTolls)
                }
            }.getOrNull()
            routing = false
            val current = nav.value ?: return@launch
            if (generation != asked || current.closureM == null || preview.value != null ||
                !Prefs.settings.value.closureDetours) return@launch
            if (alternative == null) {
                nav.value = current.copy(closureNote = "No bypass found · Follow signs")
                return@launch
            }
            spoken.clear()
            use(n.dest, alternative, n.allowTolls)
            if (Prefs.settings.value.incidentSound && !DriveState.alertsMuted.value)
                say("Road closure ahead. Taking a detour")
        }
    }

    /** Looks at traffic again. Refreshes the arrival time, and offers a quicker way if there is one. */
    private fun checkTraffic() {
        val n = nav.value ?: return
        val current = n.route ?: return
        val f = DriveState.fix.value ?: return
        if (routing || checking) return
        checking = true
        lastRouteAt = System.currentTimeMillis()
        val asked = generation
        scope.launch {
            val found = runCatching { kotlinx.coroutines.withContext(Dispatchers.IO) { options(f, n.dest, n.allowTolls) } }.getOrNull()
            checking = false
            if (asked != generation || found == null || found.firstOrNull()?.live != true) return@launch
            val same = found.firstOrNull { sameRoad(it, current) }
            val now = nav.value ?: return@launch
            if (same != null) use(now.dest, same, now.allowTolls, refresh = true)
            val best = found.minByOrNull { it.seconds } ?: return@launch
            val staying = same?.seconds ?: current.timing.remaining(current.meters - now.remainM)
            val saves = staying - best.seconds
            if (best !== same && saves >= 180 && System.currentTimeMillis() > keptUntil) {
                if (faster.value == null) say("There is a route ${(saves / 60).roundToInt()} minutes faster")
                faster.value = Faster(best, saves)
                delay(45_000)   // no answer means stay on this route
                if (faster.value?.route === best) keepRoute()
            } else faster.value = null
        }
    }

    private var saidWeak = false
    private var saidWeakAt = 0L

    /** Says so once when the signal turns poor, and not again for a couple of minutes. */
    private fun warnWeakGps(now: Long) {
        val weak = GuidanceSignal.weak.value
        if (weak && !saidWeak && now - saidWeakAt > 120_000) {
            say("Weak GPS. Directions may be off")
            saidWeakAt = now
        }
        saidWeak = weak
    }

    fun onFix(f: Fix) {
        val n = nav.value ?: return
        val now = System.currentTimeMillis()
        val r = n.route ?: return
        if (n.arrived) return

        if (f.time <= evidenceTime) return
        if (f.time - evidenceTime > 3000) clearDeparture()
        evidenceTime = f.time
        val follow = GuidanceSignal.accept(f, now)
        warnWeakGps(now)
        if (!follow) {
            drift.reset()
            clearDeparture()
            return
        }
        // Look near the last position first, then along the whole line
        var hit = nearest(r, f, segment, minOf(segment + 60, r.lats.size - 2))
        if (hit.second > 40) hit = nearest(r, f, 0, r.lats.size - 2)
        val (at, off) = hit
        val bearing = Math.toDegrees(kotlin.math.atan2(
            (r.lons[segment+1]-r.lons[segment])*cos(Math.toRadians(f.lat))*111320,
            (r.lats[segment+1]-r.lats[segment])*110540))
        val parallel = drift.update(f, off, bearing)
        val beside = off > 22 && off <= 50 && f.accuracy < 20 && f.hasBearing &&
            f.speedMps > 5 && SpeedLimitRepo.roadUnder(f)
        val rough = !GuidanceSignal.usable(f, now)
        if (!rough && (off > 50 || beside) && f.speedMps > 2) offCount++ else clearDeparture()
        // Keep counting while uncertain so a real exit can be acted on as soon as it diverges.
        val confirmed = !parallel && offCount >= (if (off > 50) 2 else 3)
        if (confirmed) {
            if (!GuidanceSignal.online.value && OfflineAreas.saved.value.isEmpty()) {
                nav.value = n.copy(error = "Off route · Waiting for internet")
            } else if (now - lastRouteAt >= 3_000) reroute(automatic = true)
            return
        }
        if (off > 50) return
        // Don't start a traffic refresh from an uncertain position on a parallel road.
        if (!parallel && offCount == 0 && GuidanceSignal.online.value && n.closureM == null &&
            r.live && now - lastRouteAt > 60_000 && n.toNextM > 400) checkTraffic()
        val tollIn = r.tolls.firstOrNull { it.endInclusive > at }?.let { it.start - at }
        if (tollIn != null && tollIn in 50.0..800.0 && spoken.add("toll" + key(r, at + tollIn))) say("Toll road ahead")

        val remain = (r.meters - at).coerceAtLeast(0.0)
        val i = r.steps.indexOfFirst { it.at > at + 6 }.let { if (it < 0) r.steps.lastIndex else it }
        val toNext = (r.steps[i].at - at).coerceAtLeast(0.0)
        val arrived = remain < 30 && !parallel && offCount == 0 && !rough
        if (arrived && n.continuation != null) { continueDrive(); return }
        val jam = if (arrived) null else jamAhead(r, at)
        nav.value = n.copy(stepIndex = i, toNextM = toNext, remainM = remain, remainSec = if (arrived) 0.0 else eta.estimate(r.timing, at, f.time, f.speedMps, f.accuracy), arrived = arrived, error = null, jam = jam)
        if (arrived) {
            say("You have arrived at ${n.dest.name}")
            val finished = ++generation
            faster.value = null
            scope.launch { delay(12_000); if (generation == finished) stop() }
        } else announce(r, r.steps[i], toNext, f.speedMps)
    }

    private fun jamAhead(r: Route, at: Double): JamAhead? {
        val section = r.jams.filter { it.incident == null && it.from > at && it.from - at <= 3200 }.minByOrNull { it.from } ?: return null
        val total = section.delaySec <= 0 && r.jams.size > 1
        val alert = JamAhead(section.from - at, section.delaySec.takeIf { it > 0 } ?: r.delaySec, total)
        val (lat, lon) = point(r, section.from)
        // Traffic refreshes shift section boundaries. Suppress nearby repeats throughout this drive.
        val settings = Prefs.settings.value
        if (settings.voiceNav && settings.jamVoice && warnedJams.none { (a, b) ->
                kotlin.math.hypot((lat - a) * 110540, (lon - b) * 111320 * cos(Math.toRadians(lat))) < 250
            }) {
            warnedJams += lat to lon
            val distance = if (alert.meters < 30) "just ahead" else "in ${spokenDistance(alert.meters)}"
            val delay = if (alert.delaySec <= 0) alert.delay else
                (if (total) "Total route delay " else "Delay ") + alert.delay.replace(" min", " minutes")
            say("Traffic jam $distance. $delay")
        }
        return alert
    }

    private fun announce(r: Route, s: NavStep, toNext: Double, mps: Float) {
        if (Prefs.settings.value.alertsOnly) return
        val near = max(40.0, mps * 6.0)
        val far = max(300.0, mps * 28.0)
        val k = key(r, s.at)   // by place, so a refreshed route doesn't repeat itself
        if (toNext <= near) { if (spoken.add("n$k")) { spoken.add("f$k"); say(s.text) } }
        else if (toNext <= far && toNext > near * 2 && spoken.add("f$k")) say("In ${spokenDistance(toNext)}, ${s.text}")
    }

    private fun key(r: Route, at: Double): String {
        var i = r.along.binarySearch(at)
        if (i < 0) i = -i - 1
        i = i.coerceIn(0, r.lats.lastIndex)
        return "%.3f,%.3f".format(r.lats[i], r.lons[i])
    }

    /** True when [a] follows roads that [b] also uses. */
    private fun sameRoad(a: Route, b: Route): Boolean {
        val k = cos(Math.toRadians(a.lats[0])) * 111_320.0
        var on = 0
        val samples = 24
        for (n in 0 until samples) {
            var i = a.along.binarySearch(a.meters * (n + 0.5) / samples)
            if (i < 0) i = -i - 1
            i = i.coerceIn(0, a.lats.lastIndex)
            val close = (0 until b.lats.size - 1).any { s ->
                val ax = (b.lons[s] - a.lons[i]) * k; val ay = (b.lats[s] - a.lats[i]) * 110_540.0
                val dx = (b.lons[s + 1] - b.lons[s]) * k; val dy = (b.lats[s + 1] - b.lats[s]) * 110_540.0
                val l2 = dx * dx + dy * dy
                val t = if (l2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / l2).coerceIn(0.0, 1.0)
                (ax + t * dx) * (ax + t * dx) + (ay + t * dy) * (ay + t * dy) < 60.0 * 60.0
            }
            if (close) on++
        }
        return on >= samples - 2
    }

    internal fun say(t: String) { if (Prefs.settings.value.voiceNav) speak?.invoke(t) }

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

    /**
     * The ways there, the one to take first. With toll roads off, toll routes are only listed when they
     * save at least 2 minutes (or there is no other way), and never come first if a free one exists.
     */
    private fun options(f: Fix, d: Place, allowTolls: Boolean): List<Route> {
        val remote = if (OfflineAreas.online()) runCatching { routes(f, d, allowTolls) }.getOrNull() else null
        val all = remote?.takeIf { it.isNotEmpty() } ?: listOf(
            OfflineAreas.route(f, d, allowTolls) ?: error("No offline path")
        )
        val distinct = ArrayList<Route>()
        all.sortedBy { it.seconds }.forEach { r ->
            if (distinct.none { it.toll == r.toll && sameRoad(r, it) && sameRoad(it, r) }) distinct += r
        }
        if (allowTolls) return distinct.take(3)
        val (paid, free) = distinct.partition { it.toll }
        if (free.isEmpty()) return paid.take(3)
        return free.take(3) + paid.filter { it.seconds <= free.first().seconds - 120 }.take(1)
    }

    private fun routes(f: Fix, d: Place, allowTolls: Boolean): List<Route> {
        val key = Prefs.settings.value.tomtomKey.trim()
        if (key.isNotEmpty()) try {
            val main = withOsmLanes(fetchTomTom(f, d, key, avoidTolls = !allowTolls, alternatives = 2), f, d)
            // Also see what the toll road would save, so it can be offered
            val withTolls = if (allowTolls) emptyList() else runCatching { fetchTomTom(f, d, key, false, 0) }.getOrDefault(emptyList())
            tomtomStatus.value = "TomTom live traffic is on"
            return main + withTolls
        } catch (e: Exception) {
            tomtomStatus.value = when (e.message) {
                "HTTP 401", "HTTP 403" -> "TomTom didn't accept the key. Check it and try again."
                "HTTP 429" -> "TomTom's free limit is used up for now"
                else -> "Couldn't reach TomTom. Using times without traffic."
            }
        }
        val main = fetch(f, d, avoidTolls = false)
        // The free server may not offer this; its toll roads are still marked above
        val free = if (allowTolls || main.none { it.toll }) emptyList() else runCatching { fetch(f, d, avoidTolls = true) }.getOrDefault(emptyList())
        return main + free
    }

    // Off once a key has been refused lanes
    @Volatile private var tomTomLanes = true

    private fun fetchTomTom(f: Fix, d: Place, key: String, avoidTolls: Boolean, alternatives: Int): List<Route> {
        val heading = if (f.hasBearing && f.speedMps > 3) "&vehicleHeading=${f.bearing.roundToInt() % 360}" else ""
        val extra = "&sectionType=toll&sectionType=traffic&maxAlternatives=$alternatives" + if (avoidTolls) "&avoid=tollRoads" else ""
        val url = "https://api.tomtom.com/routing/1/calculateRoute/${f.lat},${f.lon}:${d.lat},${d.lon}/json" +
            "?key=${URLEncoder.encode(key, "UTF-8")}&traffic=true&travelMode=car&routeType=fastest&instructionsType=text&language=en-US$heading$extra"
        val body = if (!tomTomLanes) get(url) else try {
            get("$url&sectionType=lanes")
        } catch (e: IllegalStateException) {
            if (e.message != "HTTP 400" && e.message != "HTTP 403") throw e
            get(url).also { tomTomLanes = false }
        }
        val found = JSONObject(body).getJSONArray("routes")
        return (0 until found.length()).map { tomTomRoute(found.getJSONObject(it), d) }
    }

    private fun tomTomRoute(o: JSONObject, d: Place): Route {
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
        val times = (0 until ins.length()).map { index ->
            val instruction = ins.getJSONObject(index)
            instruction.optDouble("routeOffsetInMeters") * scale to instruction.optDouble("travelTimeInSeconds")
        }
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
                NavStep(text, turn, i.optDouble("routeOffsetInMeters", 0.0) * scale,
                    exit = i.optString("exitNumber"),
                    shield = i.optJSONArray("roadNumbers")?.optString(0).orEmpty().ifBlank { i.optString("roadNumber") },
                    towns = i.optString("signpostText").ifBlank { i.optString("signpost") },
                    leaving = "EXIT" in m && "ROUNDABOUT" !in m)
            }.ifEmpty { listOf(NavStep("Arrive at ${d.name}", Turn.ARRIVE, along.last())) }
        val sections = o.optJSONArray("sections") ?: JSONArray()
        val tolls = (0 until sections.length()).map { sections.getJSONObject(it) }
            .filter { it.optString("sectionType").startsWith("TOLL") }
            .map { along[it.optInt("startPointIndex").coerceIn(0, along.lastIndex)]..along[it.optInt("endPointIndex").coerceIn(0, along.lastIndex)] }
            .sortedBy { it.start }
        val jams = (0 until sections.length()).map { sections.getJSONObject(it) }
            .filter { it.optString("sectionType") == "TRAFFIC" }
            .map {
                // Major delays, closures and near standstills are red; lighter slowdowns are yellow
                val heavy = it.optInt("magnitudeOfDelay") >= 3 || it.optString("simpleCategory") == "ROAD_CLOSURE" ||
                    it.optInt("effectiveSpeedInKmh", 100) < 20
                Jam(along[it.optInt("startPointIndex").coerceIn(0, along.lastIndex)], along[it.optInt("endPointIndex").coerceIn(0, along.lastIndex)], heavy, it.optInt("delayInSeconds", 0),
                    when (it.optString("simpleCategory")) {
                        "ROAD_CLOSURE", "ROAD_CLOSED" -> RoadIncidents.CLOSED
                        "ROAD_WORKS", "ROADWORKS", "CONSTRUCTION" -> RoadIncidents.WORK
                        else -> null
                    })
            }
        val withLanes = steps.toMutableList()
        (0 until sections.length()).map { sections.getJSONObject(it) }.filter { it.optString("sectionType") == "LANES" }.forEach { sec ->
            val from = along[sec.optInt("startPointIndex").coerceIn(0, along.lastIndex)]
            val to = along[sec.optInt("endPointIndex").coerceIn(0, along.lastIndex)]
            val i = withLanes.indexOfFirst { it.at >= from - 10 && it.at <= to + 80 }
            val a = sec.optJSONArray("lanes")
            if (i >= 0 && a != null) withLanes[i] = withLanes[i].copy(lanes = (0 until a.length()).map { n ->
                val lane = a.getJSONObject(n)
                val dirs = lane.optJSONArray("directions") ?: JSONArray()
                Lane((0 until dirs.length()).map { arrow(dirs.getString(it)) }, lane.optString("follow").takeIf { it.isNotBlank() }?.let(::arrow))
            })
        }
        return Route(lat.toDoubleArray(), lon.toDoubleArray(), along, withLanes, sum.getDouble("travelTimeInSeconds"), true, sum.optInt("trafficDelayInSeconds", 0), tolls, jams, times)
    }

    /** "SLIGHT_RIGHT" (TomTom) or "slight right" (OSRM). */
    private fun arrow(name: String): Turn = when (name.lowercase().replace('_', ' ')) {
        "left", "sharp left" -> Turn.LEFT
        "right", "sharp right" -> Turn.RIGHT
        "slight left", "merge to left" -> Turn.SLIGHT_LEFT
        "slight right", "merge to right" -> Turn.SLIGHT_RIGHT
        "uturn", "left u turn", "right u turn" -> Turn.UTURN
        else -> Turn.STRAIGHT
    }

    /** Where TomTom gave no lanes, borrow them from the free map at the same turns. */
    private fun withOsmLanes(routes: List<Route>, f: Fix, d: Place): List<Route> {
        if (routes.isEmpty() || routes.all { r -> r.steps.any { it.lanes.isNotEmpty() } }) return routes
        val osm = runCatching { fetch(f, d, avoidTolls = false, timeoutMs = 4_000) }.getOrDefault(emptyList())
        val known = osm.flatMap { o -> o.steps.filter { it.lanes.isNotEmpty() }.map { point(o, it.at) to it } }
        if (known.isEmpty()) return routes
        return routes.map { r ->
            val steps = r.steps.map { s ->
                if (s.lanes.isNotEmpty()) s else {
                    val (lat, lon) = point(r, s.at)
                    val match = known.firstOrNull { (p, o) ->
                        o.turn == s.turn && kotlin.math.abs(p.first - lat) * 110_540.0 < 50 &&
                            kotlin.math.abs(p.second - lon) * 111_320.0 * cos(Math.toRadians(lat)) < 50
                    }
                    if (match == null) s else s.copy(lanes = match.second.lanes)
                }
            }
            Route(r.lats, r.lons, r.along, steps, r.seconds, r.live, r.delaySec, r.tolls, r.jams, r.times)
        }
    }

    private fun point(r: Route, at: Double): Pair<Double, Double> {
        val i = r.along.indexOfFirst { it >= at - 1 }.let { if (it < 0) r.along.lastIndex else it }
        return r.lats[i] to r.lons[i]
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

    private fun fetch(f: Fix, d: Place, avoidTolls: Boolean, timeoutMs: Int = 15_000): List<Route> {
        val heading = if (f.hasBearing && f.speedMps > 3) "&bearings=${f.bearing.roundToInt() % 360},60;" else ""
        val base = "https://routing.openstreetmap.de/routed-car/route/v1/driving/${f.lon},${f.lat};${d.lon},${d.lat}?overview=full&geometries=geojson&steps=true&alternatives=" + if (avoidTolls) "false&exclude=toll" else "3"
        val j = JSONObject(try { get(base + heading, timeoutMs) } catch (e: Exception) { if (heading.isEmpty()) throw e else get(base, timeoutMs) })
        val found = j.getJSONArray("routes")
        return (0 until found.length()).map { osrmRoute(found.getJSONObject(it), d) }
    }

    private fun osrmRoute(o: JSONObject, d: Place): Route {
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
        var elapsed = 0.0
        val times = ArrayList<Pair<Double, Double>>()
        val tolls = ArrayList<ClosedFloatingPointRange<Double>>()
        val legs = o.getJSONArray("legs")
        for (l in 0 until legs.length()) {
            val a = legs.getJSONObject(l).getJSONArray("steps")
            for (i in 0 until a.length()) {
                val s = a.getJSONObject(i)
                val m = s.getJSONObject("maneuver")
                if (m.getString("type") != "depart") steps += step(s, m, at * scale, d).let { st -> st.copy(
                    lanes = osrmLanes(s, st.turn), exit = s.optString("exits").substringBefore(';'),
                    shield = s.optString("ref").substringBefore(';'), towns = s.optString("destinations").replace(";", " · "),
                    leaving = m.getString("type") == "off ramp"
                ) }
                val cross = s.optJSONArray("intersections")
                if (cross != null && (0 until cross.length()).any { c -> cross.getJSONObject(c).optJSONArray("classes")?.let { cl -> (0 until cl.length()).any { cl.getString(it) == "toll" } } == true }) {
                    tolls += at * scale..(at + s.getDouble("distance")) * scale
                }
                at += s.getDouble("distance")
                elapsed += s.optDouble("duration", 0.0)
                times += at * scale to elapsed
            }
        }
        if (steps.isEmpty()) steps += NavStep("Arrive at ${d.name}", Turn.ARRIVE, along.last())
        return Route(lat, lon, along, steps, o.getDouble("duration"), tolls = tolls, times = times)
    }

    private fun osrmLanes(s: JSONObject, turn: Turn): List<Lane> {
        val a = s.optJSONArray("intersections")?.optJSONObject(0)?.optJSONArray("lanes") ?: return emptyList()
        return (0 until a.length()).map { n ->
            val lane = a.getJSONObject(n)
            val ind = lane.optJSONArray("indications") ?: JSONArray()
            val arrows = (0 until ind.length()).map { arrow(ind.getString(it)) }.ifEmpty { listOf(Turn.STRAIGHT) }
            val follow = if (!lane.optBoolean("valid")) null else arrows.firstOrNull { it == turn } ?: arrows.first()
            Lane(arrows, follow)
        }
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

    internal fun get(url: String, timeoutMs: Int = 15_000): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = minOf(12_000, timeoutMs); readTimeout = timeoutMs
            setRequestProperty("User-Agent", "DriveOS/0.2 (personal car head unit)")
        }
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }
}
