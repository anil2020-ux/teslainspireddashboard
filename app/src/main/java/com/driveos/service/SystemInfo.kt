package com.driveos.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.AppOpsManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.driveos.data.DriveState
import com.driveos.data.Prefs

data class BtDevice(val name: String, val address: String, val connected: Boolean)
data class AppEntry(val label: String, val pkg: String, val icon: ImageBitmap)

enum class Support(val label: String) {
    OK("Supported"), CONNECTED("Connected"), ACCESS("Needs access"), LIMITED("Limited"), NO("Not supported"), UNTESTED("Untested")
}

data class CompatItem(val name: String, val note: String, val status: Support, val fix: Intent? = null)

/** Bluetooth, installed apps, network and the Compatibility scan. */
object SystemInfo {

    private val projectionHints = listOf("zlink", "carplay", "android auto", "autokit", "carlink", "tlink")

    fun hasBtPermission(c: Context): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(c, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun btDevices(c: Context): List<BtDevice> {
        if (!hasBtPermission(c)) return emptyList()
        val adapter = c.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
        return try {
            adapter.bondedDevices.orEmpty().map { d ->
                BtDevice(d.name ?: d.address, d.address, isConnected(d))
            }.sortedByDescending { it.connected }
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    fun btEnabled(c: Context): Boolean = try {
        c.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
    } catch (_: SecurityException) { false }

    private fun isConnected(d: BluetoothDevice): Boolean = try {
        d.javaClass.getMethod("isConnected").invoke(d) as Boolean
    } catch (_: Exception) { false }

    fun connectedPhoneName(c: Context): String? = btDevices(c).firstOrNull { it.connected }?.name

    fun online(c: Context): Boolean {
        val cm = c.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun launcherApps(c: Context): List<AppEntry> {
        val pm = c.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .filter { it.activityInfo.packageName != c.packageName }
            .map { ri ->
                AppEntry(
                    label = ri.loadLabel(pm).toString(),
                    pkg = ri.activityInfo.packageName,
                    icon = ri.loadIcon(pm).toBitmap(96, 96).asImageBitmap(),
                )
            }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
    }

    fun guessProjectionPackage(apps: List<AppEntry>): String? =
        apps.firstOrNull { a -> projectionHints.any { a.label.lowercase().contains(it) || a.pkg.lowercase().contains(it.replace(" ", "")) } }?.pkg

    fun launch(c: Context, pkg: String): Boolean {
        val i = c.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    fun hasUsageAccess(c: Context): Boolean {
        val ops = c.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun hasMediaAccess(c: Context) = MediaRepo.allowed(c)

    fun isDefaultHome(c: Context): Boolean {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return c.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == c.packageName
    }

    fun ramGb(c: Context): Double {
        val mi = ActivityManager.MemoryInfo()
        c.getSystemService(ActivityManager::class.java)?.getMemoryInfo(mi)
        return mi.totalMem / 1_073_741_824.0
    }

    fun scan(c: Context): List<CompatItem> {
        val lm = c.getSystemService(LocationManager::class.java)
        val sm = c.getSystemService(SensorManager::class.java)
        val hasGps = lm?.allProviders?.contains(LocationManager.GPS_PROVIDER) == true
        val gpsOn = hasGps && lm?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true
        val locPerm = ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val fix = DriveState.fix.value
        val sats = DriveState.satellites.value
        val appSettings = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))
        val proj = Prefs.settings.value.projectionPackage
        val hasCompass = sm?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) != null
        val btAdapter: BluetoothAdapter? = c.getSystemService(BluetoothManager::class.java)?.adapter

        return listOf(
            CompatItem(
                "GPS location",
                when {
                    !hasGps -> "No GPS on this unit"
                    !locPerm -> "Allow location for DriveOS"
                    !gpsOn -> "GPS is turned off"
                    fix == null -> "Waiting for first fix · $sats satellites"
                    else -> "±${fix.accuracy.toInt()} m · $sats satellites"
                },
                when { !hasGps -> Support.NO; !locPerm -> Support.ACCESS; !gpsOn -> Support.ACCESS; else -> Support.OK },
                if (!locPerm) appSettings else Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS),
            ),
            CompatItem(
                "Home screen launcher",
                if (isDefaultHome(c)) "DriveOS opens on startup" else "Pick DriveOS as the Home app",
                if (isDefaultHome(c)) Support.OK else Support.ACCESS,
                Intent(Settings.ACTION_HOME_SETTINGS),
            ),
            CompatItem(
                "Media controls",
                if (hasMediaAccess(c)) "Can see and control music apps" else "Allow notification access",
                if (hasMediaAccess(c)) Support.OK else Support.ACCESS,
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
            ),
            CompatItem(
                "Bluetooth",
                when {
                    btAdapter == null -> "No Bluetooth found"
                    !hasBtPermission(c) -> "Allow nearby devices for DriveOS"
                    !btEnabled(c) -> "Bluetooth is off"
                    else -> "${btDevices(c).size} paired devices"
                },
                when { btAdapter == null -> Support.NO; !hasBtPermission(c) -> Support.ACCESS; else -> Support.OK },
                if (!hasBtPermission(c)) appSettings else Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
            ),
            CompatItem(
                "Calls inside DriveOS",
                when {
                    PhoneRepo.isPhoneApp(c) -> "DriveOS is the phone app"
                    PhoneRepo.setupIntent(c) != null -> "Set it up on the Phone screen"
                    else -> "This device has no phone service apps can use"
                },
                if (PhoneRepo.isPhoneApp(c)) Support.OK else if (PhoneRepo.setupIntent(c) != null) Support.ACCESS else Support.NO,
            ),
            CompatItem(
                "Android Auto / CarPlay app",
                if (proj.isBlank()) "Not found yet, pick it in the Android Auto panel" else proj,
                if (proj.isBlank()) Support.UNTESTED else Support.OK,
            ),
            CompatItem(
                "Return-to-DriveOS guard",
                "Needs Usage access and Display over other apps",
                if (hasUsageAccess(c) && Settings.canDrawOverlays(c)) Support.OK else Support.ACCESS,
                if (!hasUsageAccess(c)) Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                else Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${c.packageName}")),
            ),
            CompatItem(
                "GPS delay",
                DriveState.fix.value?.let { "Last reading was ${"%.1f".format(DriveState.gpsDelayMs.value / 1000.0)} s old on arrival, ${DriveState.satellites.value} satellites" } ?: "No GPS reading yet",
                if (DriveState.fix.value == null) Support.UNTESTED else if (DriveState.gpsDelayMs.value < 2000) Support.OK else Support.LIMITED,
            ),
            CompatItem("Internet", if (online(c)) "Connected" else "Offline: no traffic, weather or new speed limits", if (online(c)) Support.OK else Support.LIMITED),
            CompatItem("Speed limit data", DriveState.limitStatus.value, if (DriveState.limitStatus.value.startsWith("Online")) Support.OK else Support.UNTESTED),
            CompatItem("Compass sensor", if (hasCompass) "Present" else "Heading comes from GPS instead", if (hasCompass) Support.OK else Support.NO),
            CompatItem("Steering wheel keys", "Coming in a later version", Support.UNTESTED),
            CompatItem("OBD2 adapter", "Coming in v0.2", Support.UNTESTED),
            CompatItem("Fuel level from car", "Not reported by a 2013 Corolla, range is estimated", Support.NO),
            CompatItem("This unit", "Android ${Build.VERSION.RELEASE} · ${"%.1f".format(ramGb(c))} GB RAM · ${Build.MANUFACTURER} ${Build.MODEL}", Support.OK),
        )
    }
}
