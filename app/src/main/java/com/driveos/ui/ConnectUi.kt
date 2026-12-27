package com.driveos.ui

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.service.BtRepo
import com.driveos.service.SystemInfo
import com.driveos.service.WifiNet
import com.driveos.service.WifiRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun ConnectPanel() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Tabs(listOf("Bluetooth", "Wi-Fi"), tab) { tab = it }
        if (tab == 0) BluetoothTab() else WifiTab()
    }
}

@Composable
private fun Switch(title: String, note: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { T(title, 18, weight = FontWeight.SemiBold); T(note, 13, C.dim, maxLines = 1) }
        Toggle(on, title, onChange)
    }
}

/** A device or network. Tap to open its buttons. */
@Composable
private fun Item(icon: ImageVector, name: String, status: String, good: Boolean, onClick: () -> Unit, more: (@Composable () -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().tap(onClick = onClick).clip(RoundedCornerShape(18.dp)).background(C.tile).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Glyph(icon, 22.dp, if (good) LocalAccent.current else C.dim)
            T(name, 16, weight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 1)
            T(status, 13, if (good) C.green else C.dim)
        }
        more?.invoke()
    }
}

@Composable
private fun BluetoothTab() {
    val context = LocalContext.current
    val on by BtRepo.on.collectAsStateWithLifecycle()
    val scanning by BtRepo.scanning.collectAsStateWithLifecycle()
    val paired by BtRepo.paired.collectAsStateWithLifecycle()
    val found by BtRepo.found.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) { BtRepo.start(context); onDispose { BtRepo.stopScan(context) } }
    LaunchedEffect(Unit) { while (true) { withContext(Dispatchers.IO) { BtRepo.refresh(context) }; delay(3000) } }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Switch("Bluetooth", if (!on) "Off" else paired.firstOrNull { it.connected }?.let { "Connected to ${it.name}" } ?: "On", on) {
            if (!BtRepo.setOn(context, it)) context.toast("This device won't let apps switch Bluetooth")
        }
        if (!SystemInfo.hasBtPermission(context)) T("Allow Nearby devices for DriveOS to see your devices.", 14, C.dim)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (on) {
                item { T("My devices", 13, C.dim) }
                if (paired.isEmpty()) item { T("Nothing paired yet. Tap Find devices.", 15, C.dim) }
                items(paired, key = { "p" + it.address }) { d ->
                    Item(Ic.bluetooth, d.name, if (d.connected) "Connected" else "Saved", d.connected, { open = if (open == d.address) null else d.address },
                        if (open != d.address) null else ({
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!d.connected) Btn("Connect", Modifier.weight(1f), LocalAccent.current, C.onAccent, 44.dp) {
                                    BtRepo.connect(context, d.address) { ok -> context.toast(if (ok) "Connecting to ${d.name}" else "Start the connection from ${d.name} instead") }
                                }
                                Btn("Forget", Modifier.weight(1f), height = 44.dp) { if (!BtRepo.forget(context, d.address)) context.toast("Couldn't forget ${d.name}") }
                            }
                        }))
                }
                if (found.isNotEmpty() || scanning) item { T(if (scanning) "Looking for devices" else "Found nearby", 13, C.dim, modifier = Modifier.padding(top = 6.dp)) }
                items(found, key = { "f" + it.address }) { d ->
                    Item(Ic.bluetooth, d.name, if (d.pairing) "Pairing" else "Tap to pair", false, { if (!BtRepo.pair(context, d.address)) context.toast("Couldn't pair with ${d.name}") })
                }
            }
        }
        if (on) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn(if (scanning) "Stop" else "Find devices", Modifier.weight(1f), LocalAccent.current, C.onAccent) {
                if (scanning) BtRepo.stopScan(context) else if (!BtRepo.scan(context)) context.toast("Turn on location and allow Nearby devices first")
            }
            Btn("Let phones find me", Modifier.weight(1f)) {
                context.open(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 180))
            }
        }
    }
}

@Composable
private fun WifiTab() {
    val context = LocalContext.current
    val on by WifiRepo.on.collectAsStateWithLifecycle()
    val nets by WifiRepo.nets.collectAsStateWithLifecycle()
    val current by WifiRepo.current.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<String?>(null) }
    var pass by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        var n = 0
        while (true) {
            if (n++ % 10 == 0) WifiRepo.scan(context)
            withContext(Dispatchers.IO) { WifiRepo.refresh(context) }
            delay(3000)
        }
    }
    fun join(net: WifiNet, p: String?) {
        val ok = WifiRepo.connect(context, net, p)
        context.toast(if (ok) "Connecting to ${net.ssid}" else "Couldn't connect to ${net.ssid}")
        if (ok) { open = null; pass = "" }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Switch("Wi-Fi", if (!on) "Off" else current?.let { "Connected to $it" } ?: "Not connected", on) {
            if (!WifiRepo.setOn(context, it)) context.toast("This device won't let apps switch Wi-Fi")
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (on && nets.isEmpty()) item { T("Looking for networks. Location must be on for Android to show them.", 15, C.dim) }
            if (on) items(nets, key = { it.ssid }) { net ->
                val status = when { net.connected -> "Connected"; net.saved -> "Saved"; net.secured -> "Locked"; else -> "Open" }
                Item(Ic.wifi, net.ssid, "$status · ${net.level + 1}/4", net.connected, { pass = ""; open = if (open == net.ssid) null else net.ssid },
                    if (open != net.ssid) null else ({
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (net.secured && !net.saved && !net.connected) Input(pass, "Password", password = true, onDone = { join(net, pass) }) { pass = it }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!net.connected) Btn("Connect", Modifier.weight(1f), LocalAccent.current, C.onAccent, 44.dp) {
                                    if (net.secured && !net.saved && pass.length < 8) context.toast("Enter the password, 8 characters or more")
                                    else join(net, if (net.saved || !net.secured) null else pass)
                                }
                                if (net.saved) Btn("Forget", Modifier.weight(1f), height = 44.dp) {
                                    if (!WifiRepo.forget(context, net.ssid)) context.toast("Android only lets DriveOS forget networks it added")
                                }
                            }
                        }
                    }))
            }
        }
    }
}
