package com.driveos

import com.driveos.service.Updater
import com.driveos.data.Drivers
import com.driveos.service.PhoneRepo
import android.Manifest
import android.app.KeyguardManager
import com.driveos.service.PowerScreen
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.driveos.data.Prefs
import com.driveos.data.TripsRepo
import com.driveos.service.DriveService
import com.driveos.service.MediaRepo
import com.driveos.ui.DriveOSApp
import com.driveos.service.DayNight
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val askPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { startDriveService() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        setContent { DriveOSApp() }

        lifecycleScope.launch {
            Prefs.settings.map { it.fullScreen }.distinctUntilChanged().collect { applyFullScreen() }
        }

        lifecycleScope.launch {
            // Checked every half minute too, so the screen dims by itself at sunset
            val clock = flow { while (true) { emit(DayNight.isNight()); delay(30_000) } }
            combine(Prefs.settings, clock) { s, night ->
                if (!night || !s.dimAtNight) s.brightness else if (s.brightness == 0) 35 else minOf(s.brightness, 35)
            }.distinctUntilChanged().collect { b ->
                window.attributes = window.attributes.apply { screenBrightness = if (b <= 0) -1f else b / 100f }
            }
        }
        // Show calls even when a phone or tablet is locked
        lifecycleScope.launch {
            PhoneRepo.call.map { it != null }.distinctUntilChanged().collect { inCall ->
                if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(inCall); setTurnScreenOn(inCall) }
            }
        }
        takeDial(intent)
        takeWake(intent)

        val missing = wantedPermissions().filter { !granted(it) }
        if (savedInstanceState == null && missing.isNotEmpty()) askPermissions.launch(missing.toTypedArray())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeDial(intent)
        takeWake(intent)
    }

    /** The charger came on: show over a swipe lock too, and clear it. */
    private fun takeWake(i: Intent?) {
        if (i?.getBooleanExtra(PowerScreen.FROM_POWER, false) != true || Build.VERSION.SDK_INT < 27) return
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        getSystemService(KeyguardManager::class.java)?.requestDismissKeyguard(this, null)
    }

    private fun takeDial(i: Intent?) {
        if (i?.action == Intent.ACTION_DIAL) PhoneRepo.dialRequest.value = i.data?.schemeSpecificPart.orEmpty()
    }

    override fun onResume() {
        super.onResume()
        Updater.resume(this)
        Updater.check()
        startDriveService()
        MediaRepo.start(applicationContext)
        TripsRepo.refresh()
    }

    override fun onPause() {
        Drivers.keepVolume(this)
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyFullScreen()
    }

    private fun applyFullScreen() {
        val bars = WindowInsetsControllerCompat(window, window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (Prefs.settings.value.fullScreen) bars.hide(WindowInsetsCompat.Type.systemBars())
        else bars.show(WindowInsetsCompat.Type.systemBars())
    }

    private fun granted(p: String) =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun wantedPermissions(): List<String> = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 31) { add(Manifest.permission.BLUETOOTH_CONNECT); add(Manifest.permission.BLUETOOTH_SCAN) }
    }

    /** Android 14 refuses a location service without the permission, so wait until it's granted. */
    private fun startDriveService() {
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            ContextCompat.startForegroundService(this, Intent(this, DriveService::class.java))
        }
    }
}
