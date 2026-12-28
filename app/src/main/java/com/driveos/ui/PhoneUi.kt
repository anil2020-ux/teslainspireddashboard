package com.driveos.ui

import android.Manifest
import android.content.Intent
import android.provider.CallLog
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.data.Prefs
import com.driveos.data.Drivers
import com.driveos.service.CallInfo
import com.driveos.service.PhoneRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val CallGreen = Color(0xFF34C77B)
private val KEYS = listOf("1" to "", "2" to "ABC", "3" to "DEF", "4" to "GHI", "5" to "JKL", "6" to "MNO", "7" to "PQRS", "8" to "TUV", "9" to "WXYZ", "*" to "", "0" to "+", "#" to "")

@Composable
private fun Keys(size: Int, onKey: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        KEYS.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                row.forEach { (k, sub) ->
                    Column(
                        Modifier.size(size.dp).tap(k) { onKey(k) }.clip(CircleShape).background(C.button),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) { T(k, 26, weight = FontWeight.Medium); if (sub.isNotEmpty()) T(sub, 10, C.dim) }
                }
            }
        }
    }
}

@Composable
fun PhonePanel() {
    val context = LocalContext.current
    val moving = carMoving()
    val driver by Drivers.active.collectAsStateWithLifecycle()
    val activeCall by PhoneRepo.call.collectAsStateWithLifecycle()
    var tab by remember(driver.id) { mutableIntStateOf(3) }
    val selected = if (moving && tab != 1) 3 else tab
    var number by remember { mutableStateOf("") }
    var ready by remember { mutableStateOf(PhoneRepo.isPhoneApp(context)) }
    var tick by remember { mutableIntStateOf(0) }
    var pending by remember { mutableStateOf<String?>(null) }
    val asked by PhoneRepo.dialRequest.collectAsStateWithLifecycle()
    LaunchedEffect(asked) { asked?.let { number = it; tab = 0; PhoneRepo.dialRequest.value = null } }

    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    val role = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        ready = PhoneRepo.isPhoneApp(context)
        tick++
        val p = pending; pending = null
        if (ready && p != null) PhoneRepo.dial(context, p)
        else if (!ready) context.toast("Calls stay in DriveOS only after you set it as the phone app")
    }
    fun call(n: String) {
        if (n.isBlank()) { context.toast("Enter a number first"); return }
        if (ready) { if (!PhoneRepo.dial(context, n)) context.toast("Couldn't start the call"); return }
        if (moving) { context.toast("Park to set up calling"); return }
        val i = PhoneRepo.setupIntent(context)
        if (i == null) context.toast("This device has no calling of its own. See the note on the Phone screen.")
        else { pending = n; try { role.launch(i) } catch (_: Exception) { context.toast("This device won't let apps handle calls") } }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val choices = if (moving) listOf(3, 1) else listOf(3, 1, 2, 0)
        val labels = listOf("Keypad", "Recents", "Contacts", "Favorites")
        Tabs(choices.map { labels[it] }, choices.indexOf(selected)) { tab = choices[it] }
        if (!ready && selected == 0) {
            val can = remember(tick) { PhoneRepo.setupIntent(context) != null }
            if (can) Row(
                Modifier.fillMaxWidth().tap { pending = null; PhoneRepo.setupIntent(context)?.let { role.launch(it) } }
                    .clip(RoundedCornerShape(16.dp)).background(LocalAccent.current.copy(alpha = 0.28f)).padding(horizontal = 14.dp, vertical = 9.dp),
            ) { T("Keep calls on this screen", 14, modifier = Modifier.weight(1f)); T("Set up", 14, weight = FontWeight.SemiBold) }
            else T("Calling here needs a device with its own phone service. On many car units it lives inside the maker's Bluetooth app.", 13, C.dim)
        }
        when (selected) {
            0 -> {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    T(number.ifEmpty { "Enter a number" }, if (number.isEmpty()) 17 else if (number.length > 12) 24 else 30, if (number.isEmpty()) C.dim else C.text, FontWeight.Medium, maxLines = 1)
                }
                Keys(if (ready) 68 else 60) { if (number.length < 18) number += it }
                Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.size(68.dp))
                    IconBtn(Ic.phone, "Call", size = 68.dp, iconSize = 30.dp, background = CallGreen, tint = Color(0xFF04220F), corner = 34.dp) { call(number) }
                    IconBtn(Ic.back, "Delete digit", size = 68.dp, iconSize = 26.dp, tint = C.dim, corner = 34.dp) { number = number.dropLast(1) }
                }
            }
            1 -> {
                val list by produceState(emptyList<com.driveos.service.Recent>(), tick, activeCall != null) { value = withContext(Dispatchers.IO) { PhoneRepo.recents(context) } }
                if (moving && !PhoneRepo.has(context, Manifest.permission.READ_CALL_LOG)) T("Park to enable recent calls", 16, C.dim)
                else if (!PhoneRepo.has(context, Manifest.permission.READ_CALL_LOG)) Ask("Allow call history to see recent calls here.") { perms.launch(PhoneRepo.permissions) }
                else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (list.isEmpty()) item { T("No recent calls", 15, C.dim) }
                    items(if (moving) list.take(5) else list) { r ->
                        val kind = when (r.type) { CallLog.Calls.MISSED_TYPE -> "Missed"; CallLog.Calls.OUTGOING_TYPE -> "Outgoing"; CallLog.Calls.REJECTED_TYPE -> "Declined"; else -> "Incoming" }
                        PersonRow(r.name, "$kind · ${DateUtils.getRelativeTimeSpanString(r.time)}", kind == "Missed") { call(r.number) }
                    }
                }
            }
            else -> {
                var q by remember { mutableStateOf("") }
                val list by produceState(emptyList<com.driveos.service.Person>(), tick) { value = withContext(Dispatchers.IO) { PhoneRepo.contacts(context) } }
                if (!PhoneRepo.has(context, Manifest.permission.READ_CONTACTS)) {
                    if (moving) T("Park to enable contacts", 16, C.dim)
                    else Ask("Allow contacts to see favorites and call by name.") { perms.launch(PhoneRepo.permissions) }
                } else {
                    val favorites = selected == 3
                    val stars = remember(list, driver.id) {
                        mutableStateMapOf<Long, Boolean>().apply {
                            list.forEach { put(it.id, Prefs.favorite(it.id, it.starred)) }
                        }
                    }
                    val shown = if (favorites) list.filter { stars[it.id] == true }
                        else list.filter { it.name.contains(q, true) || it.number.contains(q) }
                    if (!favorites) Input(q, "Search contacts") { q = it }
                    if (shown.isEmpty() && favorites && !moving) {
                        T("Star contacts for one-tap calling.", 16, C.dim)
                        Btn("Choose contacts", Modifier.fillMaxWidth(), height = 62.dp) { tab = 2 }
                    } else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (shown.isEmpty()) item { T(if (moving) "No favorites" else "No contacts found", 15, C.dim) }
                        items(if (moving) shown.take(5) else shown, key = { it.id }) { p ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.weight(1f)) { PersonRow(p.name, p.number, false) { call(p.number) } }
                                if (!moving) {
                                    val saved = stars[p.id] == true
                                    Box(Modifier.size(62.dp).clip(CircleShape).background(C.tile)
                                        .tap(if (saved) "Remove favorite" else "Add favorite") {
                                            Prefs.setFavorite(p.id, !saved)
                                            stars[p.id] = !saved
                                        }, contentAlignment = Alignment.Center) {
                                        T(if (saved) "★" else "☆", 28, if (saved) C.amber else C.dim)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Ask(text: String, onAllow: () -> Unit) {
    T(text, 15, C.dim)
    Btn("Allow", Modifier.fillMaxWidth(), LocalAccent.current, C.onAccent) { onAllow() }
    Spacer(Modifier.weight(1f))
}

@Composable
private fun Initial(name: String, size: Int) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(LocalAccent.current.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
        T(name.firstOrNull { it.isLetter() }?.uppercase() ?: "#", (size * 0.42f).toInt(), weight = FontWeight.SemiBold)
    }
}

@Composable
private fun PersonRow(name: String, detail: String, red: Boolean, onCall: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().tap("Call $name", onClick = onCall).clip(RoundedCornerShape(18.dp)).background(C.tile).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Initial(name, 42)
        Column(Modifier.weight(1f)) { T(name, 16, if (red) C.red else C.text, FontWeight.Medium, maxLines = 1); T(detail, 13, C.dim, maxLines = 1) }
        Glyph(Ic.phone, 22.dp, C.green)
    }
}

/** Shown on top of whatever is open while there's a call. */
@Composable
fun CallCard(c: CallInfo, modifier: Modifier) {
    val muted by PhoneRepo.muted.collectAsStateWithLifecycle()
    val speaker by PhoneRepo.speaker.collectAsStateWithLifecycle()
    val moving = carMoving()
    var pad by remember(moving) { mutableStateOf(false) }
    val time by produceState("", c.since, c.status) {
        while (true) {
            val s = if (c.since > 0) (System.currentTimeMillis() - c.since) / 1000 else 0
            value = if (c.status.isEmpty()) "%d:%02d".format(s / 60, s % 60) else c.status
            delay(1000)
        }
    }
    Column(
        modifier.card().background(Color(0xFF12161B)).blockTouches().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!pad) { Spacer(Modifier.height(20.dp)); Initial(c.name, 112); Spacer(Modifier.height(8.dp)) }
            T(c.name, 26, weight = FontWeight.SemiBold, maxLines = 1, align = TextAlign.Center)
            T(time, 17, C.dim)
        }
        if (pad) Keys(62) { PhoneRepo.tone(it[0]) }
        if (c.ringing) Row(horizontalArrangement = Arrangement.spacedBy(72.dp)) {
            Labeled("Decline") { IconBtn(Ic.hangup, "Decline", size = 84.dp, iconSize = 36.dp, background = Color(0xFFE5484D), corner = 42.dp) { PhoneRepo.hangUp() } }
            Labeled("Answer") { IconBtn(Ic.phone, "Answer", size = 84.dp, iconSize = 36.dp, background = CallGreen, tint = Color(0xFF04220F), corner = 42.dp) { PhoneRepo.answer() } }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    listOf(Triple(Ic.muted, "Mute", muted), Triple(Ic.apps, "Keypad", pad), Triple(Ic.sound, "Speaker", speaker)).filterNot { moving && it.second == "Keypad" }.forEach { (icon, label, on) ->
                        Labeled(label) {
                            IconBtn(icon, label, size = 68.dp, iconSize = 28.dp, corner = 34.dp, background = if (on) Color.White else C.button, tint = if (on) C.dock else C.text) {
                                when (label) { "Mute" -> PhoneRepo.toggleMute(); "Keypad" -> pad = !pad; else -> PhoneRepo.toggleSpeaker() }
                            }
                        }
                    }
                }
                IconBtn(Ic.hangup, "End call", size = 76.dp, iconSize = 34.dp, background = Color(0xFFE5484D), corner = 38.dp) { PhoneRepo.hangUp() }
            }
        }
    }
}

@Composable
private fun Labeled(text: String, content: @Composable () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) { content(); T(text, 13, C.dim) }
}
