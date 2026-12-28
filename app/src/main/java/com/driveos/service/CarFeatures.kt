package com.driveos.service

import android.content.Context
import android.location.Location
import com.driveos.data.DriveState
import com.driveos.data.Drivers
import com.driveos.data.Fix
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

enum class SavedPlaceSlot { HOME, WORK, FAVORITE }

/** Driver-scoped saved places and the last automatically recorded parking position. */
object CarFeaturesRepo {
    val parked = MutableStateFlow<Place?>(null)
    private var moved = false
    private var fast = 0
    /** A "play ..." voice request waiting for the music screen to pick it up. */
    val voiceMusic = MutableStateFlow<String?>(null)

    /** Where the car is parked belongs to the car, not to one driver. */
    private fun car(context: Context) = context.getSharedPreferences("driveos_car", Context.MODE_PRIVATE)

    private fun prefs(context: Context) = context.getSharedPreferences(
        "driveos_car_${Drivers.active.value.id}", Context.MODE_PRIVATE,
    )

    fun get(context: Context, slot: SavedPlaceSlot): Place? = decode(prefs(context).getString(slot.name, null))

    fun save(context: Context, slot: SavedPlaceSlot, place: Place) {
        prefs(context).edit().putString(slot.name, encode(place)).apply()
    }

    fun loadParked(context: Context) { parked.value = decode(car(context).getString("PARKED", null)) }

    fun saveParked(context: Context, fix: Fix) {
        val at = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(fix.time))
        val place = Place("Parked car", "Parked at $at", fix.lat, fix.lon)
        car(context).edit().putString("PARKED", encode(place)).apply()
        parked.value = place
    }

    /**
     * Called from the GPS service. The spot is saved as soon as the car stops, because a head unit
     * loses power without warning when the engine is turned off. Driving off forgets it.
     */
    fun onFix(context: Context, fix: Fix) {
        if (fix.accuracy > 35f) return
        if (fix.mph >= 5f) {
            // Two readings in a row, so one GPS jump doesn't forget where the car is
            if (++fast == 2) { moved = true; parked.value = null; car(context).edit().remove("PARKED").apply() }
            return
        }
        fast = 0
        if (moved && fix.mph < 2f) { saveParked(context, fix); moved = false }
    }

    fun nearestGas(): Place? = runCatching {
        val fix = DriveState.fix.value ?: return@runCatching null
        val q = "[out:json][timeout:15];nwr[\"amenity\"=\"fuel\"](around:15000,${fix.lat},${fix.lon});out center 60;"
        val conn = URL("https://overpass-api.de/api/interpreter?data=" + URLEncoder.encode(q, "UTF-8")).openConnection() as HttpURLConnection
        conn.connectTimeout = 12_000; conn.readTimeout = 20_000
        conn.setRequestProperty("User-Agent", "DriveOS/0.8 (personal car head unit)")
        val body = try { conn.inputStream.bufferedReader().use { it.readText() } } finally { conn.disconnect() }
        val els = JSONObject(body).getJSONArray("elements")
        (0 until els.length()).mapNotNull { i ->
            val e = els.getJSONObject(i)
            val at = e.optJSONObject("center") ?: e
            if (!at.has("lat")) return@mapNotNull null
            val tags = e.optJSONObject("tags")
            val name = tags?.optString("name")?.ifBlank { tags.optString("brand") }.orEmpty().ifBlank { "Gas station" }
            Place(name, "Gas station", at.getDouble("lat"), at.getDouble("lon"))
        }.minByOrNull { distance(fix.lat, fix.lon, it.lat, it.lon) }
    }.getOrNull()

    private fun distance(a: Double, b: Double, c: Double, d: Double): Float {
        val out = FloatArray(1)
        Location.distanceBetween(a, b, c, d, out)
        return out[0]
    }

    private fun encode(p: Place) = JSONObject().put("n", p.name).put("d", p.detail).put("a", p.lat).put("o", p.lon).toString()
    private fun decode(raw: String?): Place? = runCatching {
        if (raw.isNullOrBlank()) return null
        val o = JSONObject(raw)
        Place(o.getString("n"), o.getString("d"), o.getDouble("a"), o.getDouble("o"))
    }.getOrNull()
}
