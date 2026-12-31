package com.driveos.phone

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

/** One button: share this phone's GPS with the car, or stop. */
class PhoneActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var button: Button
    private val main = Handler(Looper.getMainLooper())
    private val refresh: Runnable = object : Runnable {
        override fun run() {
            status.text = SenderService.status
            button.text = if (SenderService.running) "Stop" else "Start"
            main.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (28 * resources.displayMetrics.density).toInt()
        fun text(value: String, size: Float, color: Int) = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, pad)
        }
        status = text("", 18f, Color.WHITE)
        button = Button(this).apply {
            textSize = 20f
            minHeight = pad * 3
            setOnClickListener { if (SenderService.running) stop() else start() }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.rgb(11, 13, 16))
            setPadding(pad, pad, pad, pad)
            addView(text("DriveOS Phone", 28f, Color.WHITE))
            addView(status)
            addView(button, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(text(
                "\nPair this phone with the tablet over Bluetooth. Then on the tablet open Settings, Map, GPS from, " +
                    "and pick this phone.\n\nWhile this is on, devices paired with your phone can read its location.",
                15f, Color.rgb(160, 168, 178)
            ))
        })
    }

    override fun onResume() {
        super.onResume()
        // Comes back by itself after a restart of the phone, once the app is opened
        if (!SenderService.running && getSharedPreferences("phone", MODE_PRIVATE).getBoolean("on", false) && allowed()) start()
        main.post(refresh)
    }

    override fun onPause() {
        main.removeCallbacks(refresh)
        super.onPause()
    }

    private fun needed(): List<String> = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
    }

    private fun allowed() = needed().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun start() {
        if (!allowed()) {
            val ask = needed().toMutableList()
            ask.add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) ask.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(ask.toTypedArray(), 1)
            return
        }
        getSharedPreferences("phone", MODE_PRIVATE).edit().putBoolean("on", true).apply()
        ContextCompat.startForegroundService(this, Intent(this, SenderService::class.java))
    }

    private fun stop() {
        getSharedPreferences("phone", MODE_PRIVATE).edit().putBoolean("on", false).apply()
        stopService(Intent(this, SenderService::class.java))
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        if (allowed()) start()
        else status.text = "Allow precise location and Nearby devices, then press Start"
    }
}
