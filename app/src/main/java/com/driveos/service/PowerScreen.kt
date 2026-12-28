package com.driveos.service

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import com.driveos.MainActivity

/** Android only lets a device admin switch the screen off. Locking is the one thing DriveOS asks for. */
class PowerAdmin : DeviceAdminReceiver()

/** The tablet's screen follows the car: on with the charger, off without it. */
internal object PowerScreen {
    const val FROM_POWER = "fromPower"
    private fun admin(c: Context) = ComponentName(c, PowerAdmin::class.java)
    private fun manager(c: Context) = c.getSystemService(DevicePolicyManager::class.java)

    fun canSleep(c: Context) = manager(c)?.isAdminActive(admin(c)) == true

    fun canOpen(c: Context) = Settings.canDrawOverlays(c)

    /**
     * Opens whichever Android permission is still missing, one at a time. [c] must be the screen itself:
     * Android silently drops the admin prompt when it is started as a new task.
     */
    fun askToAllow(c: Context) {
        try {
            if (!canSleep(c)) c.startActivity(
                Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                    .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin(c))
                    .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Lets DriveOS turn the screen off when the car's charger turns off.")
            ) else if (!canOpen(c)) c.startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${c.packageName}"))
            )
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    fun wake(c: Context) {
        c.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "driveos:power")
            .acquire(5_000)
        try {
            c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(FROM_POWER, true))
        } catch (_: Exception) {}
    }

    fun sleep(c: Context) {
        if (canSleep(c)) try { manager(c)?.lockNow() } catch (_: SecurityException) {}
    }
}
