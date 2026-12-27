package com.driveos.service

import android.content.Context
import android.location.Location
import com.driveos.data.DriveState
import com.driveos.data.Drivers
import com.driveos.data.Fix
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

enum class SavedPlaceSlot { HOME, WORK, FAVORITE }

/** Driver-scoped saved places and the last automatically recorded parking position. */
object CarFeaturesRepo {
    private const val STOP_AFTER_MS = 3 * 60_000L
    val parked = MutableStateFlow<Place?>(null)
    private var lastMoving: Fix? = null
    private var stoppedSince = 0L

    private fun prefs(context: Context) = context.getSharedPreferences(
        "driveos_car_${Drivers.active.value.id}", Context.MODE_PRIVATE,
    )

    fun get(context: Context, slot: SavedPlaceSlot): Place? = decode(prefs(context).getString(slot.name, null))

    fun save(context: Context, slot: SavedPlaceSlot, place: Place) {
        prefs(context).edit().putString(slot.name, encode(place)).apply()
    }

    fun loadParked(context: Context) { parked.value = decode(prefs(context).getString("PARKED", null)) }

    fun saveParked(context: Context, fix: Fix) {
        val place = Place("Parked car", "Saved when the drive ended", fix.lat, fix.lon)
        prefs(context).edit().putString("PARKED", encode(place)).apply()
        parked.value = place
    }

    /** Called from the GPS service. A parking point is saved only after a real stop. */
    fun onFix(context: Context, fix: Fix) {
        if (fix.accuracy > 35f) return
        val now = fix.time
        if (fix.mph >= 5f) {
            lastMoving = fix
            stoppedSince = 0L
            return
        }
        if (lastMoving == null) return
        if (stoppedSince == 0L) stoppedSince = now
        if (now - stoppedSince >= STOP_AFTER_MS) {
            saveParked(context, lastMoving!!)
            lastMoving = null
            stoppedSince = 0L
        }
    }

    fun finish(context: Context) {
        lastMoving?.let { saveParked(context, it) }
        lastMoving = null
        stoppedSince = 0L
    }

    suspend fun nearestGas(): Place? = runCatching {
        val fix = DriveState.fix.value ?: return@runCatching null
        NavRepo.search("gas station").minByOrNull { distance(fix.lat, fix.lon, it.lat, it.lon) }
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
