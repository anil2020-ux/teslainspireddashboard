package com.driveos.service

import com.driveos.data.Drivers
import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import java.util.concurrent.atomic.AtomicReference
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.driveos.MainActivity
import com.driveos.R
import com.driveos.data.DriveState
import com.driveos.data.Fix
import com.driveos.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Runs the whole time the car is on: GPS, trip logging, speed limits, speed alerts, weather.
 * Keeps working while Android Auto/CarPlay or another app is on screen.
 */
class DriveService : Service(), LocationListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var lm: LocationManager
    private lateinit var alerts: SpeedAlertManager
    private var gnssCallback: GnssStatus.Callback? = null
    private var btReceiver: BroadcastReceiver? = null
    private var weatherBusy = false
    private var wakeReceiver: BroadcastReceiver? = null
    private var sleptAt = 0L
    private var powerReceiver: BroadcastReceiver? = null
    @Volatile private var gpsResting = false
    // With the car off, GPS would only drain the tablet. A minute is enough to save the parking spot.
    private val gpsRest = Runnable { restGps() }
    private var movingReadings = 0
    private val motion = object : TriggerEventListener() {
        // Something moved the car: look for a minute or two to see whether it is driving
        override fun onTrigger(event: TriggerEvent?) {
            main.post {
                wakeGps()
                main.postDelayed(gpsRest, 2 * 60_000)
            }
        }
    }
    // GPS is read on its own thread, so a busy screen can't leave the speed running behind
    private val gpsThread = HandlerThread("gps").apply { start() }
    private val main = Handler(Looper.getMainLooper())
    private val latest = AtomicReference<Fix?>(null)
    private val work = Runnable { latest.getAndSet(null)?.let(::useFix) }

    override fun onCreate() {
        super.onCreate()
        CarFeaturesRepo.loadParked(this)
        startAsForeground()
        alerts = SpeedAlertManager(this)
        NavRepo.speak = { alerts.say(it) }
        lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        startLocation()
        PhoneGps.load()
        PhoneGps.start(this, { !gpsResting }, ::accept)
        registerBluetoothWatch()
        registerWakeWatch()
        registerPowerWatch()
        scope.launch { RouteWeather.monitor() }
        ShareRepo.init(this)
        scope.launch { ShareRepo.run() }
        scope.launch {
            while (isActive) {
                if (NavRepo.nav.value != null || NavRepo.preview.value != null) {
                    GuidanceSignal.update(applicationContext, DriveState.fix.value)
                }
                delay(2_000)
            }
        }
        scope.launch {
            while (isActive) {
                maybeRefreshWeather()
                delay(if (DriveState.weather.value == null && DriveState.fix.value == null) 2_000 else 60_000)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        cancelSleep()
        PhoneGps.stop()
        TripTracker.finish(this)
        try { lm.removeUpdates(this) } catch (_: Exception) {}
        main.removeCallbacks(work)
        main.removeCallbacks(gpsRest)
        powerReceiver?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        gpsThread.quitSafely()
        gnssCallback?.let { try { lm.unregisterGnssStatusCallback(it) } catch (_: Exception) {} }
        btReceiver?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        NavRepo.speak = null
        wakeReceiver?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        alerts.release()
        scope.cancel()
        super.onDestroy()
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("drive", "Driving", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n: Notification = NotificationCompat.Builder(this, "drive")
            .setSmallIcon(R.drawable.ic_stat_drive)
            .setContentTitle("DriveOS is running")
            .setContentText("GPS, trip log and speed alerts are on")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
    }

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            DriveState.limitStatus.value = "Location permission needed"
            return
        }
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, gpsThread.looper)
            DriveState.gpsEnabled.value = lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
        } catch (e: Exception) {
            DriveState.gpsEnabled.value = false
        }
        val cb = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                var used = 0
                for (i in 0 until status.satelliteCount) if (status.usedInFix(i)) used++
                DriveState.satellites.value = used
            }
        }
        try {
            lm.registerGnssStatusCallback(cb, Handler(Looper.getMainLooper()))
            gnssCallback = cb
        } catch (_: Exception) {}
    }

    override fun onLocationChanged(location: Location) {
        // How old the reading already is when the unit hands it over
        val age = ((SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000).coerceIn(0L, 600_000L)
        // The phone's position wins while it is coming in
        if (PhoneGps.fresh()) return
        val fix = Fix(
            lat = location.latitude,
            lon = location.longitude,
            speedMps = if (location.hasSpeed()) location.speed else 0f,
            bearing = location.bearing,
            hasBearing = location.hasBearing(),
            accuracy = if (location.hasAccuracy()) location.accuracy else 50f,
            time = System.currentTimeMillis() - age,
        )
        accept(fix, age)
    }

    /** A reading from the tablet's GPS or the phone's. */
    private fun accept(fix: Fix, age: Long) {
        DriveState.gpsDelayMs.value = age
        DriveState.fix.value = fix
        // Everything else only ever works on the newest reading, never on a queue of old ones
        latest.set(fix)
        main.removeCallbacks(work)
        main.post(work)
    }

    private val incidentWarnings = IncidentWarnings()

    private fun useFix(fix: Fix) {
        if (fix.speedMps > DRIVING_MPS && sleepJob?.isActive == true) cancelSleep()
        unpluggedDrive(fix)
        TripTracker.onFix(this, fix)
        NavRepo.onFix(fix)
        Landmarks.update(scope)
        Narrator.onFix(this, fix, scope)
        HomeDrive.onFix(this, fix)
        SpeedLimitRepo.onFix(fix, scope)
        StateWatch.onFix(fix, scope)
        val settings = Prefs.settings.value
        if (settings.incidentSigns || settings.incidentSound || settings.closureDetours) {
            RoadIncidents.update(fix, settings.tomtomKey.trim(), scope)
            NavRepo.checkClosures(fix, RoadIncidents.signs.value, settings.closureDetours)
            if (settings.incidentSound && !DriveState.alertsMuted.value && settings.warnVolume > 0 &&
                incidentWarnings.check(NavRepo.nav.value, RoadIncidents.signs.value, SystemClock.elapsedRealtime())) {
                alerts.incident(settings.warnVolume)
            }
        }
        alerts.schoolZone(SpeedLimitRepo.schoolZone.value, DriveState.alertsMuted.value || !settings.schoolChime, settings.warnVolume)
        DriveState.overLimit.value = alerts.update(
            mph = fix.mph,
            limit = DriveState.speedLimitMph.value,
            s = Prefs.settings.value,
            muted = DriveState.alertsMuted.value,
        )
    }

    // Older Android versions call these, so they must exist
    override fun onProviderEnabled(provider: String) { DriveState.gpsEnabled.value = true }
    override fun onProviderDisabled(provider: String) { DriveState.gpsEnabled.value = false }
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

    private suspend fun maybeRefreshWeather() {
        val f = DriveState.fix.value ?: return
        val w = DriveState.weather.value
        val stale = w == null || System.currentTimeMillis() - w.updatedAt > 15 * 60_000 ||
            Math.abs(w.lat - f.lat) + Math.abs(w.lon - f.lon) > 0.035
        if (!stale || weatherBusy) return
        weatherBusy = true
        try {
            DriveState.weather.value = withContext(Dispatchers.IO) { WeatherRepo.fetch(applicationContext, f.lat, f.lon) }
        } catch (_: Exception) {
            // keep the last forecast, try again next minute
        } finally {
            weatherBusy = false
        }
    }

    /** Many units sleep with the ignition instead of shutting down. Ask who's driving when they wake. */
    private fun registerWakeWatch() {
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val now = System.currentTimeMillis()
                if (intent.action == Intent.ACTION_SCREEN_OFF) sleptAt = now
                else {
                    wakeGps()
                    if (sleptAt > 0 && now - sleptAt > 2 * 60_000) Drivers.ask()
                }
            }
        }
        val f = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON) }
        ContextCompat.registerReceiver(this, r, f, ContextCompat.RECEIVER_EXPORTED)
        wakeReceiver = r
    }

    /**
     * The car is off. With a motion sensor the GPS can stop until something moves. Without one it
     * only looks once a minute, so a drive with the tablet unplugged is still noticed.
     */
    @SuppressLint("MissingPermission")
    private fun restGps() {
        val screenOn = getSystemService(android.os.PowerManager::class.java).isInteractive
        if (NavRepo.nav.value != null || screenOn && !Prefs.settings.value.screenWithPower) {
            main.removeCallbacks(gpsRest)
            main.postDelayed(gpsRest, 5 * 60_000)
            return
        }
        if (!ParkSense.charging(applicationContext)) TripTracker.disconnected(applicationContext)
        gpsResting = true
        PhoneGps.drop()
        movingReadings = 0
        try { lm.removeUpdates(this) } catch (_: Exception) {}
        if (!Prefs.settings.value.recordUnplugged) return
        val sensors = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
        if (sensor != null && sensors.requestTriggerSensor(motion, sensor)) return
        try { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 60_000L, 0f, this, gpsThread.looper) } catch (_: Exception) {}
    }

    /** Notices driving with the power off, and keeps the GPS on for as long as it goes on. */
    private fun unpluggedDrive(fix: Fix) {
        if (fix.speedMps <= DRIVING_MPS || fix.accuracy > 35f) { movingReadings = 0; return }
        if (!Prefs.settings.value.recordUnplugged || ParkSense.charging(applicationContext)) return
        // One reading is enough when looking only once a minute; otherwise two, against GPS jumps
        if (gpsResting) wakeGps() else if (++movingReadings < 2) return
        TripTracker.rolling()
        main.removeCallbacks(gpsRest)
        if (Prefs.settings.value.screenWithPower) main.postDelayed(gpsRest, 5 * 60_000)
    }

    private fun wakeGps() {
        main.removeCallbacks(gpsRest)
        if (!gpsResting) return
        gpsResting = false
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            try { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, gpsThread.looper) } catch (_: Exception) {}
        }
    }

    private var sleepJob: kotlinx.coroutines.Job? = null

    /** Really on the road (over 8 mph, just now). A parked GPS drifts, and an old fix says nothing. */
    private fun driving(): Boolean {
        val fix = DriveState.fix.value ?: return false
        return System.currentTimeMillis() - fix.time < 5_000 && fix.speedMps > DRIVING_MPS
    }

    private fun cancelSleep() {
        sleepJob?.cancel()
        DriveMoments.goodbye.value = null
    }

    private fun scheduleSleep(farewell: Boolean) {
        sleepJob = scope.launch {
            if (farewell) delay(10_000)
            DriveMoments.goodbye.value = null
            // Retry for tablets that light up a second time after losing external power.
            for (wait in longArrayOf(0, 1_500, 2_500)) {
                delay(wait)
                if (ParkSense.charging(applicationContext) || PhoneRepo.call.value != null ||
                    !Prefs.settings.value.screenWithPower || driving()) return@launch
                PowerScreen.sleep(applicationContext)
            }
        }
    }

    private val DRIVING_MPS = 3.6f

    private fun registerPowerWatch() {
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val s = Prefs.settings.value
                if (intent.action == Intent.ACTION_POWER_CONNECTED) {
                    cancelSleep()
                    TripTracker.connected()
                    wakeGps()
                    if (s.screenWithPower) {
                        PowerScreen.wake(applicationContext)
                    }
                    if (s.musicWithPower) startMusic()
                } else {
                    main.removeCallbacks(music)
                    // A plug that shakes loose on the road must not black out the map or cut the song
                    val moving = driving()
                    val lastDriver = if (!moving) TripTracker.homeDriver(applicationContext) else null
                    TripTracker.disconnected(applicationContext, moving)
                    if (moving || PhoneRepo.call.value != null) return
                    if (s.musicWithPower) MediaRepo.pause()
                    cancelSleep()
                    if (lastDriver != null) DriveMoments.farewell(lastDriver)
                    if (lastDriver != null || s.screenWithPower) scheduleSleep(lastDriver != null)
                    if (!s.screenWithPower) return
                    main.postDelayed(gpsRest, 60_000)
                }
            }
        }
        val f = IntentFilter().apply { addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED) }
        ContextCompat.registerReceiver(this, r, f, ContextCompat.RECEIVER_EXPORTED)
        powerReceiver = r
        // The tablet itself was just switched on by the car
        if (Prefs.settings.value.musicWithPower && SystemClock.elapsedRealtime() < 3 * 60_000 &&
            ParkSense.charging(applicationContext)) startMusic()
    }

    private var musicTries = 0
    private var musicAskedAt = 0L
    private val music: Runnable = object : Runnable {
        override fun run() {
            if (PhoneRepo.call.value != null || !ParkSense.charging(applicationContext)) return
            MediaRepo.start(applicationContext)
            // Once it has played, or been paused by hand, it is the driver's to control
            if (MediaRepo.nowPlaying.value?.playing == true || MediaRepo.playedAt > musicAskedAt || MediaRepo.pausedByHandAt > musicAskedAt) return
            MediaRepo.play()
            // The music app can take a while to wake up
            if (++musicTries < 4) main.postDelayed(this, 4_000)
        }
    }

    private fun startMusic() {
        if (Prefs.settings.value.musicSource != "Phone" && BitChordBridge.isInstalled(applicationContext))
            BitChordLibrary.connect(applicationContext)
        musicTries = 0
        musicAskedAt = SystemClock.elapsedRealtime()
        main.removeCallbacks(music)
        main.postDelayed(music, 2_500)
    }

    /** When a phone connects, optionally pull DriveOS back if Android Auto/CarPlay opened by itself. */
    private fun registerBluetoothWatch() {
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (Prefs.settings.value.returnGuard) ProjectionGuard.watch(applicationContext, scope)
            }
        }
        try {
            ContextCompat.registerReceiver(
                this, r, IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED), ContextCompat.RECEIVER_EXPORTED
            )
            btReceiver = r
        } catch (_: Exception) {}
    }
}
