@file:Suppress("DEPRECATION")

package com.driveos.service

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow

data class FoundDevice(val name: String, val address: String, val pairing: Boolean)

/** Bluetooth switch, search, pair and forget, without leaving DriveOS. */
@SuppressLint("MissingPermission")
object BtRepo {
    val on = MutableStateFlow(false)
    val scanning = MutableStateFlow(false)
    val paired = MutableStateFlow<List<BtDevice>>(emptyList())
    val found = MutableStateFlow<List<FoundDevice>>(emptyList())

    private var receiver: BroadcastReceiver? = null
    private fun adapter(c: Context): BluetoothAdapter? = c.getSystemService(BluetoothManager::class.java)?.adapter

    fun start(c: Context) {
        refresh(c)
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, i: Intent) {
                val d = i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                when (i.action) {
                    BluetoothDevice.ACTION_FOUND, BluetoothDevice.ACTION_NAME_CHANGED -> if (d != null) try {
                        val name = d.name
                        // Nameless beacons are noise in the list
                        if (!name.isNullOrBlank() && d.bondState != BluetoothDevice.BOND_BONDED)
                            found.value = found.value.filter { it.address != d.address } + FoundDevice(name, d.address, false)
                    } catch (_: SecurityException) {}
                    BluetoothAdapter.ACTION_DISCOVERY_STARTED -> scanning.value = true
                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> scanning.value = false
                    BluetoothDevice.ACTION_BOND_STATE_CHANGED -> if (d != null) {
                        val st = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
                        found.value = if (st == BluetoothDevice.BOND_BONDED) found.value.filter { it.address != d.address }
                        else found.value.map { if (it.address == d.address) it.copy(pairing = st == BluetoothDevice.BOND_BONDING) else it }
                    }
                }
                refresh(ctx)
            }
        }
        val f = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND); addAction(BluetoothDevice.ACTION_NAME_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED); addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED); addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        ContextCompat.registerReceiver(c.applicationContext, r, f, ContextCompat.RECEIVER_EXPORTED)
        receiver = r
    }

    fun refresh(c: Context) {
        on.value = SystemInfo.btEnabled(c)
        paired.value = SystemInfo.btDevices(c)
    }

    fun setOn(c: Context, v: Boolean): Boolean = try {
        adapter(c)?.let { if (v) it.enable() else it.disable() } == true
    } catch (_: SecurityException) { false }

    fun scan(c: Context): Boolean = try {
        found.value = emptyList()
        adapter(c)?.let { if (it.isDiscovering) it.cancelDiscovery(); it.startDiscovery() } == true
    } catch (_: SecurityException) { false }

    fun stopScan(c: Context) { try { adapter(c)?.cancelDiscovery() } catch (_: SecurityException) {} }

    fun pair(c: Context, address: String): Boolean = try {
        stopScan(c)
        adapter(c)?.getRemoteDevice(address)?.createBond() == true
    } catch (_: Exception) { false }

    fun forget(c: Context, address: String): Boolean = try {
        val d = adapter(c)!!.getRemoteDevice(address)
        d.javaClass.getMethod("removeBond").invoke(d) as Boolean
    } catch (_: Exception) { false }

    /** Android has no public connect call. Works on most older units, newer ones may refuse. */
    fun connect(c: Context, address: String, done: (Boolean) -> Unit) {
        val a = adapter(c) ?: return done(false)
        val d = try { a.getRemoteDevice(address) } catch (_: Exception) { return done(false) }
        var left = 2; var ok = false
        fun finish(r: Boolean) { ok = ok || r; if (--left == 0) done(ok) }
        listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET).forEach { profile ->
            val asked = try {
                a.getProfileProxy(c.applicationContext, object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(p: Int, proxy: BluetoothProfile) {
                        val r = try { proxy.javaClass.getMethod("connect", BluetoothDevice::class.java).invoke(proxy, d) as Boolean } catch (_: Exception) { false }
                        a.closeProfileProxy(p, proxy)
                        finish(r)
                    }
                    override fun onServiceDisconnected(p: Int) {}
                }, profile)
            } catch (_: Exception) { false }
            if (!asked) finish(false)
        }
    }
}

data class WifiNet(val ssid: String, val level: Int, val secured: Boolean, val wpa3Only: Boolean, val saved: Boolean, val connected: Boolean)

/**
 * Wi-Fi switch, list and connect inside DriveOS.
 * Works because DriveOS targets Android 9. Apps that target 10 or newer aren't allowed to do this.
 */
@SuppressLint("MissingPermission")
object WifiRepo {
    val on = MutableStateFlow(false)
    val nets = MutableStateFlow<List<WifiNet>>(emptyList())
    val current = MutableStateFlow<String?>(null)

    private fun wm(c: Context) = c.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private fun String.bare() = removeSurrounding("\"")

    fun refresh(c: Context) {
        try {
            val w = wm(c)
            on.value = w.isWifiEnabled
            val now = w.connectionInfo?.ssid?.bare()?.takeIf { w.connectionInfo.networkId != -1 && it != WifiManager.UNKNOWN_SSID }
            current.value = now
            val saved = w.configuredNetworks.orEmpty().mapNotNull { it.SSID?.bare() }.toSet()
            nets.value = w.scanResults.orEmpty().filter { !it.SSID.isNullOrBlank() }
                .groupBy { it.SSID }.map { (ssid, l) ->
                    val b = l.maxBy { it.level }
                    val cap = b.capabilities.orEmpty()
                    WifiNet(
                        ssid, WifiManager.calculateSignalLevel(b.level, 4),
                        secured = listOf("WPA", "WEP", "SAE", "PSK").any { it in cap },
                        wpa3Only = "SAE" in cap && "PSK" !in cap,
                        saved = ssid in saved, connected = ssid == now,
                    )
                }.sortedWith(compareByDescending<WifiNet> { it.connected }.thenByDescending { it.saved }.thenByDescending { it.level })
        } catch (_: SecurityException) {}
    }

    fun setOn(c: Context, v: Boolean): Boolean = try { wm(c).setWifiEnabled(v) } catch (_: SecurityException) { false }
    fun scan(c: Context) { try { wm(c).startScan() } catch (_: SecurityException) {} }

    /** [password] null = use the saved one, or an open network. */
    fun connect(c: Context, n: WifiNet, password: String?): Boolean = try {
        val w = wm(c)
        val old = w.configuredNetworks.orEmpty().firstOrNull { it.SSID == "\"${n.ssid}\"" }
        val id = if (old != null && password == null) old.networkId else {
            val cfg = WifiConfiguration().apply {
                SSID = "\"${n.ssid}\""
                if (!n.secured) allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
                else {
                    if (n.wpa3Only && Build.VERSION.SDK_INT >= 30) setSecurityParams(WifiConfiguration.SECURITY_TYPE_SAE)
                    preSharedKey = "\"${password.orEmpty()}\""
                }
            }
            val added = w.addNetwork(cfg)
            if (added == -1 && old != null) old.networkId else added
        }
        id != -1 && w.enableNetwork(id, true) && w.reconnect()
    } catch (_: Exception) { false }

    fun forget(c: Context, ssid: String): Boolean = try {
        val w = wm(c)
        w.configuredNetworks.orEmpty().filter { it.SSID == "\"$ssid\"" }.map { w.removeNetwork(it.networkId) }.any { it }
    } catch (_: SecurityException) { false }
}
