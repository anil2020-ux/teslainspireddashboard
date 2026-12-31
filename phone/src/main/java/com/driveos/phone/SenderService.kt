package com.driveos.phone

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.util.Locale
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Waits for the car's dashboard to connect over Bluetooth and sends it this phone's position.
 * The GPS only runs while the dashboard is connected.
 */
class SenderService : Service() {

    companion object {
        /** The same id as in DriveOS. */
        private val SERVICE: UUID = UUID.fromString("6f0d7a52-3b7e-4c6a-9a0e-d21f5c8b4e11")
        private const val STOP = "stop"

        @Volatile var running = false
        @Volatile var status = "Off"
    }

    private val main = Handler(Looper.getMainLooper())
    private var thread: Thread? = null
    @Volatile private var server: BluetoothServerSocket? = null
    @Volatile private var client: BluetoothSocket? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            getSharedPreferences("phone", MODE_PRIVATE).edit().putBoolean("on", false).apply()
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this, 1, notice(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } catch (_: Exception) {
            // Android won't let it start from the background; opening the app starts it again
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        if (thread == null) thread = Thread(::serve, "sender").also { it.start() }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        status = "Off"
        thread?.interrupt()
        thread = null
        close()
        super.onDestroy()
    }

    private fun close() {
        try { server?.close() } catch (_: Exception) {}
        try { client?.close() } catch (_: Exception) {}
    }

    private fun notice(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("send", "Sharing GPS with the car", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, PhoneActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, SenderService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, "send")
            .setSmallIcon(R.drawable.ic_stat_drive)
            .setContentTitle("DriveOS Phone is on")
            .setContentText("Your car can use this phone's GPS")
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun serve() {
        val me = Thread.currentThread()
        while (!me.isInterrupted) {
            try {
                val adapter = getSystemService(BluetoothManager::class.java)?.adapter
                if (adapter?.isEnabled != true) {
                    status = "Turn on Bluetooth"
                    Thread.sleep(3_000)
                    continue
                }
                status = "Waiting for the car"
                val listening = adapter.listenUsingRfcommWithServiceRecord("DriveOS GPS", SERVICE)
                server = listening
                val socket = listening.use { it.accept() }
                client = socket
                socket.use(::send)
            } catch (_: InterruptedException) {
                break
            } catch (_: Exception) {
                try { Thread.sleep(2_000) } catch (_: InterruptedException) { break }
            }
        }
    }

    /** Runs until the dashboard disconnects, which shows up as a failed write. */
    @SuppressLint("MissingPermission", "WakelockTimeout")
    private fun send(socket: BluetoothSocket) {
        status = "Connected to the car"
        val queue = LinkedBlockingQueue<Location>()
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) { queue.offer(location) }
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        val lm = getSystemService(LocationManager::class.java)
        val awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DriveOS:send")
        awake.acquire()
        main.post {
            try {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper())
            } catch (_: Exception) {
                status = "Location is not allowed or is turned off"
            }
        }
        try {
            val out = socket.outputStream
            while (!Thread.currentThread().isInterrupted) {
                var next = queue.poll(2, TimeUnit.SECONDS)
                while (queue.isNotEmpty()) next = queue.poll()   // only the newest matters
                out.write((next?.let(::line) ?: "WAIT\n").toByteArray())
                out.flush()
            }
        } finally {
            main.post { lm.removeUpdates(listener) }
            awake.release()
        }
    }

    private fun line(l: Location): String {
        val age = ((SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000).coerceAtLeast(0L)
        return String.format(
            Locale.US, "GPS,%.7f,%.7f,%.2f,%.1f,%.1f,%d\n",
            l.latitude, l.longitude,
            if (l.hasSpeed()) l.speed else 0f,
            if (l.hasBearing()) l.bearing else -1f,
            if (l.hasAccuracy()) l.accuracy else 50f,
            age,
        )
    }
}
