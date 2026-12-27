package com.driveos.service

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.driveos.MainActivity
import com.driveos.data.DriveState
import com.driveos.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * After a phone connects, watches ~8 s. If the Android Auto/CarPlay app comes up and you didn't tap
 * the button, brings DriveOS back. Needs Usage access + Display over other apps.
 */
object ProjectionGuard {

    fun watch(context: Context, scope: CoroutineScope) {
        val pkg = Prefs.settings.value.projectionPackage
        if (pkg.isBlank()) return
        if (!SystemInfo.hasUsageAccess(context) || !Settings.canDrawOverlays(context)) return
        val startedAt = System.currentTimeMillis()
        scope.launch {
            repeat(16) {
                delay(500)
                if (System.currentTimeMillis() - DriveState.projectionOpenedByUserAt < 15_000) return@launch
                if (lastForegroundPackage(context, startedAt - 1000) == pkg) {
                    context.startActivity(
                        Intent(context, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    )
                    return@launch
                }
            }
        }
    }

    private fun lastForegroundPackage(context: Context, since: Long): String? {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = usm.queryEvents(since, System.currentTimeMillis())
        val e = android.app.usage.UsageEvents.Event()
        var last: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == 1) last = e.packageName // 1 = moved to foreground / activity resumed
        }
        return last
    }
}
