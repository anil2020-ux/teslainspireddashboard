package com.driveos.service

import android.content.Context
import com.driveos.data.DriveState
import com.driveos.data.Fix
import com.driveos.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.cos
import kotlin.math.hypot

/** A place worth hearing about. [where] is "on your right" and the like. */
data class TripFact(val title: String, val where: String, val words: String, val ai: Boolean)

/**
 * On a longer drive, picks the few best known places beside the route from Wikipedia and tells
 * about each as it comes up. Never near a turn, never twice.
 */
object Narrator {
    val showing = MutableStateFlow<TripFact?>(null)

    private const val MIN_TRIP_M = 30_000.0
    private const val SKIP_START_M = 2_000.0
    private const val APART_M = 20_000.0

    private class Spot(val title: String, val lat: Double, val lon: Double, val score: Int, val along: Double, var words: String = "", var ai: Boolean = false)

    private var trip: Place? = null
    private var spots = listOf<Spot>()
    private var lastAt = 0L
    private var hideAt = 0L
    private var retryAt = 0L
    private var loading = false

    private val dull = Regex("highway|interstate|road|route|school district|census|county|radio|television|station|election|list of|newspaper|company|shooting|murder|massacre|crash|disaster|killing|attack", RegexOption.IGNORE_CASE)
    private val openers = listOf(
        "Look %s: %n.", "Coming up %s, %n.", "Here's one for you. %n is %s.",
        "%n is just ahead, %s.", "Quick story while you drive. That's %n, %s.", "Heads up, %n %s.",
    )

    fun onFix(context: Context, f: Fix, scope: CoroutineScope) {
        val now = System.currentTimeMillis()
        if (showing.value != null && now > hideAt) showing.value = null
        val n = NavRepo.nav.value
        val r = n?.route
        if (!Prefs.settings.value.tripFacts || r == null || n.arrived) {
            if (n == null) { trip = null; spots = emptyList(); showing.value = null }
            return
        }
        if (trip != n.dest) {
            if (loading || now < retryAt || r.meters < MIN_TRIP_M) return
            loading = true
            val dest = n.dest
            val heard = store(context).getStringSet("heard", emptySet()).orEmpty()
            scope.launch {
                val found = withContext(Dispatchers.IO) { runCatching { plan(r, heard) }.getOrNull() }
                loading = false
                if (found == null) retryAt = System.currentTimeMillis() + 60_000 else { spots = found; trip = dest }
            }
            return
        }
        // Quiet near turns, on calls, when muted, and for a while after the last one
        if (n.toNextM < 600 || PhoneRepo.call.value != null || DriveState.alertsMuted.value || now - lastAt < 4 * 60_000 || f.speedMps < 4) return
        var car = 0
        var carGap = Double.MAX_VALUE
        for (i in r.lats.indices) { val d = meters(f.lat, f.lon, r.lats[i], r.lons[i]); if (d < carGap) { carGap = d; car = i } }
        for (s in spots) {
            var k = 0
            var gap = Double.MAX_VALUE
            for (i in r.lats.indices) { val d = meters(s.lat, s.lon, r.lats[i], r.lons[i]); if (d < gap) { gap = d; k = i } }
            val ahead = r.along[k] - r.along[car]
            if (ahead < 200 || ahead > 2_500) continue
            val j = minOf(k + 1, r.lats.lastIndex); val h = maxOf(j - 1, 0)
            val east = cos(Math.toRadians(s.lat))
            val dx = (r.lons[j] - r.lons[h]) * east; val dy = r.lats[j] - r.lats[h]
            val px = (s.lon - r.lons[k]) * east; val py = s.lat - r.lats[k]
            val side = if (dx * py - dy * px > 0) "on your left" else "on your right"
            val where = if (gap < 150) "right by the road" else if (gap > 2_000) "a little way off $side" else side
            val opener = openers.random().replace("%s", where).replace("%n", s.title.substringBefore(','))
            showing.value = TripFact(s.title.substringBefore(','), where, s.words, s.ai)
            hideAt = now + 40_000
            lastAt = now
            spots = spots - s
            store(context).edit().putStringSet("heard", heard(context) + s.title).apply()
            // An AI story brings its own opening, so only say where to look
            NavRepo.speak?.invoke(if (s.ai) "${where.replaceFirstChar { it.uppercase() }}. ${s.words}" else "$opener ${s.words}")
            return
        }
    }

    private fun store(c: Context) = c.getSharedPreferences("narrator", Context.MODE_PRIVATE)
    private fun heard(c: Context): Set<String> = store(c).getStringSet("heard", emptySet()).orEmpty()

    private fun meters(a: Double, b: Double, c: Double, d: Double) =
        hypot((c - a) * 110_540.0, (d - b) * 111_320.0 * cos(Math.toRadians(a)))

    private fun wiki(q: String) = JSONObject(NavRepo.get("https://en.wikipedia.org/w/api.php?action=query&format=json&formatversion=2&$q", 10_000))
        .optJSONObject("query")?.optJSONArray("pages")

    /** The best known places along the whole drive, spread out. Longer articles stand for better known. */
    private fun plan(r: Route, heard: Set<String>): List<Spot> {
        val all = HashMap<String, Spot>()
        val step = maxOf(8_000.0, r.meters / 40)
        var at = SKIP_START_M
        while (at < r.meters) {
            val i = r.along.indexOfFirst { it >= at }.let { if (it < 0) r.lats.lastIndex else it }
            val pages = wiki("generator=geosearch&ggscoord=${r.lats[i]}%7C${r.lons[i]}&ggsradius=5000&ggslimit=50&prop=coordinates%7Cinfo%7Cdescription&colimit=50")
            for (n in 0 until (pages?.length() ?: 0)) {
                val p = pages!!.getJSONObject(n)
                val title = p.optString("title")
                val c = p.optJSONArray("coordinates")?.optJSONObject(0) ?: continue
                val score = p.optInt("length")
                // With the AI a place can come round again, told from another side
                if ((!Storyteller.ready && title in heard) || score < 8_000 || dull.containsMatchIn(title + " " + p.optString("description"))) continue
                all[title] = Spot(title, c.getDouble("lat"), c.getDouble("lon"), score, r.along[i])
            }
            at += step
        }
        val picks = ArrayList<Spot>()
        for (s in all.values.sortedByDescending { if (it.title in heard) it.score / 3 else it.score }) {
            if (picks.size >= 8) break
            if (picks.none { kotlin.math.abs(it.along - s.along) < APART_M }) picks += s
        }
        return picks.filter { s ->
            val page = wiki("prop=extracts&exintro=1&explaintext=1&exsentences=${if (Storyteller.ready) 10 else 3}&titles=" + URLEncoder.encode(s.title, "UTF-8"))
            val source = page?.optJSONObject(0)?.optString("extract").orEmpty()
            val story = if (source.length > 40) Storyteller.tell(s.title, source) else null
            s.ai = story != null
            s.words = story ?: tidy(source)
            s.words.length > 40
        }
    }

    /** Drops pronunciations in brackets and keeps it short enough to hear while driving. */
    private fun tidy(text: String): String {
        var t = text
        repeat(3) { t = t.replace(Regex("\\s*\\([^()]*\\)"), "") }
        t = t.replace(Regex("\\s+"), " ").trim()
        if (t.length <= 300) return t
        val cut = t.lastIndexOf(". ", 300)
        return if (cut > 60) t.substring(0, cut + 1) else t.take(297) + "..."
    }
}
