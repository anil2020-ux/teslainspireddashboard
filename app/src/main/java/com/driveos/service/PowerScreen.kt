package com.driveos.service

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.driveos.MainActivity

/** Android only lets a device admin switch the screen off. Locking is the one thing DriveOS asks for. */
class PowerAdmin : DeviceAdminReceiver()

/** The tablet's screen follows the car: on with the charger, off without it. */
internal object PowerScreen {
    private fun admin(c: Context) = ComponentName(c, PowerAdmin::class.java)
    private fun manager(c: Context) = c.getSystemService(DevicePolicyManager::class.java)

    fun canSleep(c: Context) = manager(c)?.isAdminActive(admin(c)) == true

    fun askToAllow(c: Context) {
        if (canSleep(c)) return
        c.startActivity(
            Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin(c))
                .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Lets DriveOS turn the screen off when the car's charger turns off.")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    @Suppress("DEPRECATION")
    fun wake(c: Context) {
        c.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "driveos:power")
            .acquire(5_000)
        try {
            c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {}
    }

    fun sleep(c: Context) {
        if (canSleep(c)) try { manager(c)?.lockNow() } catch (_: SecurityException) {}
    }
}
