package com.driveos.service

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.SystemClock
import com.driveos.data.Fix
import com.driveos.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID

/**
 * Location from the driver's Android phone (the DriveOS Phone app) over Bluetooth.
 * The tablet's own GPS stays on and takes over whenever the phone goes quiet.
 */
object PhoneGps {
    /** The same id as in the phone app. */
    private val SERVICE: UUID = UUID.fromString("6f0d7a52-3b7e-4c6a-9a0e-d21f5c8b4e11")
    private const val FRESH_MS = 4_000L

    /** Bluetooth address of the chosen phone, blank when the tablet's GPS is used. */
    val address = MutableStateFlow("")
    /** True while the phone's readings are the ones on screen. */
    val live = MutableStateFlow(false)

    @Volatile private var lastGood = 0L
    @Volatile private var socket: BluetoothSocket? = null
    private var thread: Thread? = null

    fun load() { address.value = Prefs.car("phoneGps", "") }

    fun choose(device: String) {
        Prefs.setCar("phoneGps", device)
        Prefs.setCar("gpsAsked", "yes")
        address.value = device
        drop()
    }

    fun fresh(): Boolean {
        val ok = lastGood > 0 && SystemClock.elapsedRealtime() - lastGood < FRESH_MS
        if (live.value != ok) live.value = ok
        return ok
    }

    /** One line from the phone: GPS,lat,lon,speed,bearing or -1,accuracy,age in ms. */
    fun parse(line: String, now: Long): Fix? {
        val p = line.split(',')
        if (p.size != 7 || p[0] != "GPS") return null
        val lat = p[1].toDoubleOrNull() ?: return null
        val lon = p[2].toDoubleOrNull() ?: return null
        val speed = p[3].toFloatOrNull() ?: return null
        val bearing = p[4].toFloatOrNull() ?: return null
        val accuracy = p[5].toFloatOrNull() ?: return null
        val age = p[6].toLongOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || !(speed >= 0f && speed < 150f)) return null
        if (!(accuracy >= 0f) || age !in 0L..10_000L) return null
        return Fix(lat, lon, speed, if (bearing >= 0f) bearing else 0f, bearing >= 0f, accuracy, now - age)
    }

    /** Keeps the link up for as long as [wanted] says so. */
    @SuppressLint("MissingPermission")
    fun start(context: Context, wanted: () -> Boolean, onFix: (Fix, Long) -> Unit) {
        stop()
        val app = context.applicationContext
        thread = Thread {
            val me = Thread.currentThread()
            while (!me.isInterrupted) {
                val device = address.value
                if (device.isNotBlank() && wanted()) try {
                    val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter
                    if (adapter?.isEnabled == true) {
                        adapter.getRemoteDevice(device).createRfcommSocketToServiceRecord(SERVICE).use { s ->
                            socket = s
                            s.connect()
                            val lines = s.inputStream.bufferedReader()
                            while (!me.isInterrupted && wanted() && address.value == device) {
                                val line = lines.readLine() ?: break
                                val now = System.currentTimeMillis()
                                val fix = parse(line, now)
                                // A very rough phone reading is no reason to silence the tablet
                                if (fix != null && fix.accuracy <= 100f) {
                                    lastGood = SystemClock.elapsedRealtime()
                                    live.value = true
                                    onFix(fix, now - fix.time)
                                } else fresh()
                            }
                        }
                    }
                } catch (_: Exception) {
                    // Phone away, app closed or Bluetooth off: try again shortly
                }
                socket = null
                lastGood = 0L
                live.value = false
                try { Thread.sleep(5_000) } catch (_: InterruptedException) { break }
            }
        }.apply { name = "phone-gps"; isDaemon = true; start() }
    }

    /** Closes the link; the loop reconnects if it is still wanted. */
    fun drop() {
        lastGood = 0L
        try { socket?.close() } catch (_: Exception) {}
    }

    fun stop() {
        thread?.interrupt()
        thread = null
        drop()
    }
}
