package com.driveos.data

import android.content.Context
import android.media.AudioManager
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

data class Driver(val id: String, val name: String, val color: Long, val owner: Boolean)

/**
 * Who is driving. Each driver has their own settings, volume and recent places.
 * Things that belong to the car (mileage, gas, tank, TomTom key) stay shared.
 */
object Drivers {
    val list = MutableStateFlow<List<Driver>>(emptyList())
    val active = MutableStateFlow(Driver("owner", "Owner", 0xFF3E8BFF, true))
    /** True while the "Who's driving?" screen should show. */
    val asking = MutableStateFlow(false)

    val colors = listOf(0xFF3E8BFF, 0xFF2FBF71, 0xFFF5A524, 0xFFE5484D, 0xFFA77BF3, 0xFF2BB8C4)

    fun init(context: Context) {
        list.value = try {
            val a = JSONArray(Prefs.car("drivers", "[]"))
            (0 until a.length()).map { a.getJSONObject(it) }
                .map { Driver(it.getString("id"), it.getString("name"), it.getLong("color"), it.getBoolean("owner")) }
        } catch (_: Exception) { emptyList() }
        if (list.value.none { it.owner }) list.value = listOf(active.value) + list.value
        val id = Prefs.car("driver_active", "owner")
        active.value = list.value.firstOrNull { it.id == id } ?: list.value.first { it.owner }
        Prefs.openDriver(context, active.value.id)
        ask()
    }

    /** Called when the car starts. With one driver there's nothing to ask. */
    fun ask() { if (list.value.size > 1) asking.value = true }

    fun choose(context: Context, d: Driver) {
        if (d.id != active.value.id) {
            keepVolume(context)
            active.value = d
            Prefs.setCar("driver_active", d.id)
            Prefs.openDriver(context, d.id)
            applyVolume(context)
        }
        asking.value = false
    }

    fun add(name: String): Driver {
        val used = list.value.map { it.color }
        val d = Driver("d" + System.currentTimeMillis(), name.trim().take(20), colors.firstOrNull { it !in used } ?: colors[list.value.size % colors.size], false)
        list.value = list.value + d
        save()
        return d
    }

    fun change(d: Driver) {
        list.value = list.value.map { if (it.id == d.id) d else it }
        if (active.value.id == d.id) active.value = d
        save()
    }

    fun remove(context: Context, d: Driver) {
        if (d.owner || d.id == active.value.id) return
        list.value = list.value.filter { it.id != d.id }
        Prefs.deleteDriver(context, d.id)
        save()
    }

    private fun save() {
        val a = JSONArray()
        list.value.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("color", it.color).put("owner", it.owner)) }
        Prefs.setCar("drivers", a.toString())
    }

    // ---- Volume, remembered as a percent ----

    fun keepVolume(c: Context) {
        if (com.driveos.service.HomeDrive.softened) return
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        Prefs.setMediaVolume(am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max)
    }

    private fun applyVolume(c: Context) {
        val v = Prefs.mediaVolume()
        if (v < 0) return
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        try { am.setStreamVolume(AudioManager.STREAM_MUSIC, (v * max / 100f).roundToInt(), 0) } catch (_: SecurityException) {}
    }
}
