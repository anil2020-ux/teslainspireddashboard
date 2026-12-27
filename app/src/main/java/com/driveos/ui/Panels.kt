package com.driveos.ui

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.data.AppSettings
import com.driveos.data.DriveState
import com.driveos.data.Prefs
import com.driveos.data.TripsRepo
import com.driveos.data.VehicleMath
import com.driveos.service.AppEntry
import com.driveos.service.BtDevice
import com.driveos.service.MediaRepo
import com.driveos.service.SystemInfo
import com.driveos.service.WeatherRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.Locale

@Composable
private fun PanelTitle(text: String, side: String? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        T(text, 18, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (side != null) T(side, 13, C.dim)
    }
}

@Composable
private fun Tile(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(C.tile).padding(horizontal = 14.dp, vertical = 11.dp)) { content() }
}

// ---------------------------------------------------------------- Music

@Composable
fun MusicPanel() {
    val context = LocalContext.current
    val np by MediaRepo.nowPlaying.collectAsStateWithLifecycle()
    val access by MediaRepo.hasAccess.collectAsStateWithLifecycle()
    val n = np

    if (!access) {
        Column(Modifier.fillMaxSize().padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            PanelTitle("Music")
            T("To show and control what's playing, turn on notification access for DriveOS. You only do this once.", 15, C.dim)
            Btn("Turn on access", Modifier.fillMaxWidth(), LocalAccent.current, C.onAccent, 56.dp) {
                context.open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }
        return
    }

    var position by remember(n) {
        mutableStateOf(when {
            n == null -> 0L
            else -> n.positionMs
        })
    }
    LaunchedEffect(n) {
        while (true) {
            position = when {
                n == null -> 0L
                n.playing && n.positionAt > 0 ->
                    n.positionMs + ((SystemClock.elapsedRealtime() - n.positionAt) * n.speed).toLong()
                else -> n.positionMs
            }
            delay(500)
        }
    }

    // Cover art fills the card and melts into a dark shade of its own color
    val art = n?.art
    val base by animateColorAsState(remember(art) { ambient(art) }, tween(600), label = "ambient")
    var showQueue by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(base)) {
        if (art != null) {
            Image(remember(art) { art.asImageBitmap() }, null, Modifier.fillMaxWidth().height(400.dp), contentScale = ContentScale.Crop)
        } else {
            Box(
                Modifier.fillMaxWidth().height(330.dp)
                    .background(Brush.verticalGradient(listOf(LocalAccent.current.copy(alpha = 0.35f), Color.Transparent))),
                contentAlignment = Alignment.Center,
            ) { Glyph(Ic.music, 88.dp, Color(0xB3FFFFFF)) }
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to Color.Transparent, 0.32f to base.copy(alpha = 0.05f), 0.6f to base.copy(alpha = 0.93f), 0.7f to base),
            ),
        )
        Column(
            Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.Bottom),
        ) {
            if (n != null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        T("SOURCE", 11, C.dim, weight = FontWeight.SemiBold)
                        T(n.sourceName ?: n.appPackage?.substringAfterLast('.') ?: "Media session", 14, C.text, maxLines = 1)
                    }
                    if (n.queue.isNotEmpty()) {
                        Btn(if (showQueue) "Hide queue" else "Up next · ${n.queue.size}", height = 42.dp) { showQueue = !showQueue }
                    }
                }
                if (showQueue && n.queue.isNotEmpty()) {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xA80A0D12)).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        T("UP NEXT", 11, C.dim, weight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                        n.queue.take(6).forEachIndexed { index, track ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { MediaRepo.playQueueItem(track.id) }.padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                T("${index + 1}", 13, LocalAccent.current, weight = FontWeight.SemiBold, modifier = Modifier.width(24.dp))
                                Column(Modifier.weight(1f)) {
                                    T(track.title, 14, C.text, maxLines = 1)
                                    if (!track.subtitle.isNullOrBlank()) T(track.subtitle!!, 12, C.dim, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
            Column {
                T(n?.title ?: "Nothing playing", 26, weight = FontWeight.SemiBold, maxLines = 1)
                T(n?.artist ?: if (n == null) "Start music on your phone or in any app" else " ", 16, Color(0xD9FFFFFF), maxLines = 1)
            }
            if (n != null && n.durationMs > 0) {
                val pos = position.coerceIn(0, n.durationMs)
                Column {
                    // Tap anywhere on the line to jump there
                    Box(
                        Modifier.fillMaxWidth().height(28.dp).pointerInput(n.durationMs) {
                            detectTapGestures { MediaRepo.seekTo((it.x / size.width * n.durationMs).toLong()) }
                        },
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(Color(0x40FFFFFF)))
                        Box(Modifier.fillMaxWidth(pos.toFloat() / n.durationMs).height(5.dp).clip(CircleShape).background(Color.White))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        T(mmss(pos), 13, Color(0xD9FFFFFF)); T(mmss(n.durationMs), 13, Color(0xD9FFFFFF))
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconBtn(Ic.prev, "Previous track", size = 68.dp, iconSize = 32.dp, corner = 34.dp) { MediaRepo.previous() }
                IconBtn(
                    if (n?.playing == true) Ic.pause else Ic.play, if (n?.playing == true) "Pause" else "Play",
                    size = 84.dp, iconSize = 36.dp, background = Color.White, tint = C.dock, corner = 42.dp,
                ) { MediaRepo.playPause() }
                IconBtn(Ic.next, "Next track", size = 68.dp, iconSize = 32.dp, corner = 34.dp) { MediaRepo.next() }
            }
        }
    }
}

/** Average color of the cover, darkened enough for white text. */
private fun ambient(art: Bitmap?): Color {
    val dark = Color(0xFF0E1115)
    if (art == null) return dark
    return try {
        val soft = if (art.config == Bitmap.Config.HARDWARE) art.copy(Bitmap.Config.ARGB_8888, false) else art
        lerp(Color(Bitmap.createScaledBitmap(soft, 1, 1, true).getPixel(0, 0)), dark, 0.78f)
    } catch (_: Exception) { dark }
}

private fun mmss(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

// ---------------------------------------------------------------- Phone

@Composable
fun PhonePanel() {
    val context = LocalContext.current
    var number by remember { mutableStateOf("") }
    val keys = listOf("1" to "", "2" to "ABC", "3" to "DEF", "4" to "GHI", "5" to "JKL", "6" to "MNO", "7" to "PQRS", "8" to "TUV", "9" to "WXYZ", "*" to "", "0" to "+", "#" to "")

    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(Modifier.fillMaxWidth().height(52.dp), contentAlignment = Alignment.Center) {
            T(
                number.ifEmpty { "Enter a number" }, if (number.isEmpty()) 18 else if (number.length > 12) 26 else 34,
                if (number.isEmpty()) C.dim else C.text, FontWeight.Medium, maxLines = 1,
            )
        }
        keys.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                row.forEach { (k, sub) ->
                    Column(
                        Modifier.size(80.dp).tap(k) { if (number.length < 18) number += k }.clip(CircleShape).background(C.button),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        T(k, 28, weight = FontWeight.Medium)
                        if (sub.isNotEmpty()) T(sub, 11, C.dim)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(80.dp))
            IconBtn(Ic.phone, "Call", size = 80.dp, iconSize = 32.dp, background = Color(0xFF34C77B), tint = Color(0xFF04220F), corner = 40.dp) {
                if (number.isEmpty()) context.toast("Enter a number first")
                else context.open(
                    Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number))),
                    "No phone app answered. Open the unit's Bluetooth phone app from Apps.",
                )
            }
            IconBtn(Ic.back, "Delete digit", size = 80.dp, iconSize = 28.dp, tint = C.dim, corner = 40.dp) { number = number.dropLast(1) }
        }
    }
}

// ---------------------------------------------------------------- Bluetooth

@Composable
fun BluetoothPanel() {
    val context = LocalContext.current
    val state by produceState<Pair<Boolean, List<BtDevice>>>(true to emptyList()) {
        while (true) {
            value = withContext(Dispatchers.IO) { SystemInfo.btEnabled(context) to SystemInfo.btDevices(context) }
            delay(4000)
        }
    }
    val (on, devices) = state
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PanelTitle("Bluetooth", if (on) "On" else "Off")
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!SystemInfo.hasBtPermission(context)) {
                T("DriveOS needs the Nearby devices permission to list your devices.", 15, C.dim)
            } else if (devices.isEmpty()) {
                T("No paired devices. Some head units keep phone pairing inside their own Bluetooth app, so your phone may be connected and not show here.", 15, C.dim)
            }
            devices.forEach { d ->
                Tile(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        T(d.name, 16, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1)
                        T(if (d.connected) "Connected" else "Not connected", 13, if (d.connected) C.green else C.dim)
                    }
                }
            }
        }
        Btn("Pair or manage devices", Modifier.fillMaxWidth()) { context.open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
    }
}

// ---------------------------------------------------------------- Apps

@Composable
private fun rememberApps(): List<AppEntry>? {
    val context = LocalContext.current
    val apps by produceState<List<AppEntry>?>(null) { value = withContext(Dispatchers.IO) { SystemInfo.launcherApps(context) } }
    return apps
}

@Composable
private fun AppGrid(apps: List<AppEntry>, modifier: Modifier = Modifier, onPick: (AppEntry) -> Unit) {
    LazyVerticalGrid(
        GridCells.Fixed(3), modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(apps, key = { it.pkg }) { a ->
            Column(
                Modifier.height(108.dp).tap { onPick(a) }.clip(RoundedCornerShape(20.dp)).background(C.tile).padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            ) {
                Image(a.icon, null, Modifier.size(50.dp))
                T(a.label, 13, maxLines = 1, align = TextAlign.Center)
            }
        }
    }
}

@Composable
fun AppsPanel(onInternalInDriveOS: (Screen) -> Unit = {}) {
    val context = LocalContext.current
    val apps = rememberApps()
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PanelTitle("Apps", apps?.let { "${it.size}" })
        if (apps == null) T("Loading", 15, C.dim)
        else AppGrid(apps, Modifier.weight(1f)) { a ->
            when {
                isMusicApp(a) -> onInternalInDriveOS(Screen.MUSIC)
                isPhoneApp(a) -> onInternalInDriveOS(Screen.PHONE)
                isNavigationApp(a) -> onInternalInDriveOS(Screen.MAP)
                isBluetoothApp(a) -> onInternalInDriveOS(Screen.BLUETOOTH)
                isSettingsApp(a) -> onInternalInDriveOS(Screen.SETTINGS)
                else -> {
                    if (a.pkg == Prefs.settings.value.projectionPackage) DriveState.projectionOpenedByUserAt = System.currentTimeMillis()
                    if (!SystemInfo.launch(context, a.pkg)) context.toast("Can't open ${a.label}")
                }
            }
        }
    }
}

private fun isMusicApp(app: AppEntry): Boolean {
    val id = "${app.label} ${app.pkg}".lowercase(Locale.ROOT)
    return listOf("spotify", "youtube music", "pandora", "tidal", "amazon music", "deezer", "music", "radio").any(id::contains)
}

private fun isPhoneApp(app: AppEntry): Boolean {
    val id = "${app.label} ${app.pkg}".lowercase(Locale.ROOT)
    return listOf("dialer", "phone", "contacts").any(id::contains)
}

private fun isNavigationApp(app: AppEntry): Boolean {
    val id = "${app.label} ${app.pkg}".lowercase(Locale.ROOT)
    return listOf("google maps", "waze", "navigation", "maps").any(id::contains)
}

private fun isBluetoothApp(app: AppEntry): Boolean {
    val id = "${app.label} ${app.pkg}".lowercase(Locale.ROOT)
    return id.contains("bluetooth")
}

private fun isSettingsApp(app: AppEntry): Boolean {
    val id = "${app.label} ${app.pkg}".lowercase(Locale.ROOT)
    return id.contains("settings") || id.contains("system ui")
}

// ---------------------------------------------------------------- Android Auto / CarPlay

@Composable
fun ProjectionPanel(s: AppSettings) {
    val context = LocalContext.current
    val apps = rememberApps()
    var picking by remember { mutableStateOf(false) }

    LaunchedEffect(apps) {
        if (apps != null && s.projectionPackage.isBlank()) {
            SystemInfo.guessProjectionPackage(apps)?.let { p -> Prefs.update { it.copy(projectionPackage = p) } }
        }
    }
    val chosen = apps?.firstOrNull { it.pkg == s.projectionPackage }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PanelTitle("Android Auto and CarPlay")
        if (picking && apps != null) {
            T("Pick the app your unit uses, like ZLink.", 14, C.dim)
            AppGrid(apps, Modifier.weight(1f)) { a -> Prefs.update { it.copy(projectionPackage = a.pkg) }; picking = false }
            return@Column
        }
        T("Opens only when you tap the button below.", 14, C.dim)
        Btn(
            if (chosen != null) "Open ${chosen.label}" else "Choose the app first",
            Modifier.fillMaxWidth(), LocalAccent.current, C.onAccent, 64.dp,
        ) {
            if (chosen == null) picking = true
            else {
                DriveState.projectionOpenedByUserAt = System.currentTimeMillis()
                if (!SystemInfo.launch(context, chosen.pkg)) context.toast("Can't open ${chosen.label}")
            }
        }
        Btn("Change app", Modifier.fillMaxWidth()) { picking = true }
        SettingRow("Return to DriveOS if it opens by itself", "Watches for 8 seconds after your phone connects") {
            Toggle(s.returnGuard, "Return to DriveOS") { on -> Prefs.update { it.copy(returnGuard = on) } }
        }
        if (s.returnGuard) {
            if (!SystemInfo.hasUsageAccess(context)) {
                Btn("Allow usage access", Modifier.fillMaxWidth()) { context.open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            }
            if (!Settings.canDrawOverlays(context)) {
                Btn("Allow display over other apps", Modifier.fillMaxWidth()) {
                    context.open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                }
            }
        }
        Spacer(Modifier.weight(1f))
        T("Best fix: turn off auto-start inside the ZLink app's own settings, if it has that option.", 13, C.dim)
    }
}

// ---------------------------------------------------------------- Weather

@Composable
fun WeatherPanel(s: AppSettings) {
    val context = LocalContext.current
    val weather by DriveState.weather.collectAsStateWithLifecycle()
    val w = weather
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PanelTitle("Weather", w?.let { "Updated " + DateFormat.getTimeFormat(context).format(Date(it.updatedAt)) })
        if (w == null) {
            T("Waiting for GPS and internet.", 15, C.dim)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Glyph(weatherIcon(w.code), 72.dp, Color(0xFFF5C04A))
            Column {
                T(Fmt.temp(w.tempF, s), 54, weight = FontWeight.Bold)
                T("${WeatherRepo.describe(w.code)} · feels like ${Fmt.temp(w.feelsF, s)}", 15, C.dim)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat("High / low", "${Fmt.temp(w.highF, s)} / ${Fmt.temp(w.lowF, s)}", Modifier.weight(1f))
            Stat("Wind", "${Fmt.speed(w.windMph.toFloat(), s)} ${Fmt.speedUnit(s)} ${w.windDir}", Modifier.weight(1f))
            Stat("Rain", "${w.rainPct}%", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            w.hourly.forEach { h ->
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(C.tile).padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) { T(h.label, 12, C.dim); T(Fmt.temp(h.tempF, s), 17, weight = FontWeight.SemiBold); T("${h.rainPct}%", 12, C.dim) }
            }
        }
        w.daily.forEach { d ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                T(d.label, 15, modifier = Modifier.weight(1f))
                T(WeatherRepo.describe(d.code) + if (d.rainPct >= 20) " ${d.rainPct}%" else "", 15, C.dim, modifier = Modifier.weight(2f))
                T("${Fmt.temp(d.highF, s)} / ${Fmt.temp(d.lowF, s)}", 15)
            }
        }
        Spacer(Modifier.weight(1f))
        T("Weather data by Open-Meteo.com", 11, C.dim)
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Tile(modifier) { T(label, 13, C.dim); T(value, 17, weight = FontWeight.SemiBold, maxLines = 1) }
}

// ---------------------------------------------------------------- Trips

@Composable
fun TripsPanel(s: AppSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sum by TripsRepo.summary.collectAsStateWithLifecycle()

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openOutputStream(uri)!!.bufferedWriter().use { it.write(tripsCsv()) }
                    true
                } catch (_: Exception) { false }
            }
            context.toast(if (ok) "Trips saved" else "Couldn't save the file")
        }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PanelTitle("Trips", VehicleMath.odometer(s, sum.totalMiles)?.let { "Odometer ~" + Fmt.dist(it, s, 0) })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat("Today", Fmt.dist(sum.today, s), Modifier.weight(1f))
            Stat("This week", Fmt.dist(sum.week, s), Modifier.weight(1f))
            Stat("This month", Fmt.dist(sum.month, s), Modifier.weight(1f))
        }
        Tile(Modifier.fillMaxWidth()) {
            val top = (sum.last7.maxOfOrNull { it.miles } ?: 0.0).coerceAtLeast(1.0)
            Row(Modifier.fillMaxWidth().height(130.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                sum.last7.forEach { d ->
                    Column(
                        Modifier.weight(1f).fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom,
                    ) {
                        T("%.0f".format(Locale.US, if (s.metric) d.miles * 1.609344 else d.miles), 12, C.dim)
                        Box(
                            Modifier.fillMaxWidth().height((3 + 84 * d.miles / top).dp)
                                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                .background(if (d.label == "Today") LocalAccent.current else Color(0xFF55606C)),
                        )
                        T(d.label, 12, C.dim, maxLines = 1)
                    }
                }
            }
        }
        T("Driving time this month: ${hm(sum.monthDriveSec)}", 13, C.dim)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (sum.recent.isEmpty()) item { T("Trips show up here after your first drive.", 15, C.dim) }
            items(sum.recent, key = { it.id }) { t ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        T(DateFormat.format(if (s.clock24) "EEE MMM d, H:mm" else "EEE MMM d, h:mm a", Date(t.start)).toString(), 15)
                        T("${hm(t.movingSec)} · top ${Fmt.speed(t.maxMph.toFloat(), s)} ${Fmt.speedUnit(s)}", 13, C.dim)
                    }
                    T(Fmt.dist(t.miles, s), 16, weight = FontWeight.SemiBold)
                }
            }
        }
        Btn("Export CSV", Modifier.fillMaxWidth()) {
            try { export.launch("driveos-trips.csv") } catch (_: Exception) { context.toast("This unit has no file picker") }
        }
    }
}

private fun hm(sec: Long): String = if (sec >= 3600) "${sec / 3600} h ${sec / 60 % 60} min" else "${sec / 60} min"

private fun tripsCsv(): String {
    val f = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    return buildString {
        append("start,end,miles,driving_minutes,top_mph\n")
        TripsRepo.all().forEach { t ->
            append("${f.format(Date(t.start))},${f.format(Date(t.end))},")
            append("%.2f,%.1f,%.0f\n".format(Locale.US, t.miles, t.movingSec / 60.0, t.maxMph))
        }
    }
}
