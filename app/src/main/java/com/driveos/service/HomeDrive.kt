package com.driveos.service

import android.content.Context
import android.media.AudioManager
import com.driveos.data.DriveState
import com.driveos.data.Drivers
import com.driveos.data.Fix
import com.driveos.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

data class GoingHome(val title: String, val detail: String, val night: Boolean, val arrived: Boolean)

/** Driving back home is quieter: a warm screen after dark, softer music and a hello and welcome. */
object HomeDrive {
    val state = MutableStateFlow<GoingHome?>(null)
    /** Music is turned down for now, so it mustn't be remembered as the driver's volume. */
    @Volatile var softened = false
        private set
    private var before = -1
    private var after = -1
    private var greeted: Place? = null
    private var welcomed: Place? = null

    fun onFix(c: Context, f: Fix) {
        val n = NavRepo.nav.value
        val home = CarFeaturesRepo.get(c, SavedPlaceSlot.HOME)
        val to = n?.continuation?.destination ?: n?.dest
        if (!Prefs.settings.value.calmHome || n == null || home == null || to == null ||
            hypot((to.lat - home.lat) * 110_540.0, (to.lon - home.lon) * 111_320.0 * cos(Math.toRadians(home.lat))) > 200
        ) {
            if (n == null) { greeted = null; welcomed = null }
            end(c)
            return
        }
        val name = Drivers.active.value.name.takeUnless { it.equals("Driver", true) || it.equals("Me", true) || it.equals("Owner", true) }
        val you = name?.let { ", $it" }.orEmpty()
        val night = DayNight.isNight()
        val arrived = n.arrived
        val minutes = (n.remainSec / 60).roundToInt().coerceAtLeast(1)
        val title = if (arrived) "Welcome home$you" else if (night) "Long day$you" else "Heading home$you"
        val detail = if (arrived) "You made it." else "$minutes ${if (minutes == 1) "minute" else "minutes"} home"
        state.value = GoingHome(title, detail, night, arrived)
        soften(c)
        // Wait until the car is really moving, and never talk over a call
        if (PhoneRepo.call.value != null || DriveState.alertsMuted.value) return
        if (arrived) {
            if (welcomed != to) { welcomed = to; NavRepo.say("Welcome home$you") }
        } else if (greeted != to && f.speedMps > 3 && n.remainM > 500) {
            greeted = to
            NavRepo.say("$title. $detail.")
        }
    }

    private fun soften(c: Context) {
        if (softened) return
        val am = c.getSystemService(AudioManager::class.java) ?: return
        before = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        after = (before * 0.7f).roundToInt()
        softened = true
        try { am.setStreamVolume(AudioManager.STREAM_MUSIC, after, 0) } catch (_: SecurityException) {}
    }

    private fun end(c: Context) {
        state.value = null
        if (!softened) return
        val am = c.getSystemService(AudioManager::class.java)
        // Leave it alone if the driver turned it up or down on the way
        if (am != null && am.getStreamVolume(AudioManager.STREAM_MUSIC) == after) {
            try { am.setStreamVolume(AudioManager.STREAM_MUSIC, before, 0) } catch (_: SecurityException) {}
        }
        softened = false
    }
}
