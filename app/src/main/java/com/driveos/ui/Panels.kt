package com.driveos.ui

import androidx.compose.ui.unit.min
import androidx.compose.foundation.layout.BoxWithConstraints
import com.driveos.service.NowPlaying
import androidx.activity.compose.BackHandler
import android.content.ContentValues
import android.os.Build
import android.app.DatePickerDialog
import androidx.compose.runtime.DisposableEffect
import java.time.LocalDate
import android.provider.MediaStore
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextFieldDefaults
import android.text.format.DateFormat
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.driveos.service.BitChordBridge
import com.driveos.service.CarFeaturesRepo
import com.driveos.service.BitChordLibrary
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
fun MusicPanel(expanded: Boolean, toggle: () -> Unit, onConnect: () -> Unit) {
    val moving = carMoving()
    val context = LocalContext.current
    val np by MediaRepo.nowPlaying.collectAsStateWithLifecycle()
    val access by MediaRepo.hasAccess.collectAsStateWithLifecycle()
    val n = np
    val source by Prefs.settings.collectAsStateWithLifecycle()
    val phone = source.musicSource == "Phone"
    val bitChord = remember { BitChordBridge.isInstalled(context) }
    var browsing by rememberSaveable { mutableStateOf(false) }
    val voice by CarFeaturesRepo.voiceMusic.collectAsStateWithLifecycle()
    LaunchedEffect(voice) { if (voice != null && !moving) browsing = true }
    // Ready before you press anything, so Play can carry on where you left off
    LaunchedEffect(bitChord, phone) { if (bitChord && !phone) BitChordLibrary.connect(context.applicationContext) }

    // Keep checking while this is on screen, so access counts the moment it's given
    LaunchedEffect(Unit) { while (true) { MediaRepo.start(context.applicationContext); delay(if (MediaRepo.hasAccess.value) 5000 else 1000) } }

    if (!access) {
        if (moving) { T("Park to set up music", 20, modifier = Modifier.padding(28.dp)); return }
        Column(Modifier.fillMaxSize().padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            PanelTitle("Music")
            T("To show and control what's playing, turn on notification access for DriveOS. You only do this once.", 15, C.dim)
            Btn("Turn on access", Modifier.fillMaxWidth(), LocalAccent.current, C.onAccent, 56.dp) {
                context.open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            T("Switch is grey or won't stay on? Open App info below, tap the three dots, choose Allow restricted settings, then try again.", 14, C.dim)
            Btn("App info", Modifier.fillMaxWidth()) {
                context.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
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
    // The queue gets the whole card to itself, so nothing sits on top of the cover
    LaunchedEffect(moving) { if (moving) { browsing = false; showQueue = false } }
    BackHandler(showQueue) { showQueue = false }
    if (!moving && browsing && !phone) { BitChordView(base) { browsing = false }; return }
    if (!moving && showQueue && n != null) {
        QueueView(n, base) { showQueue = false }
        return
    }
    var lyrics by rememberSaveable { mutableStateOf(true) }
    val search: (() -> Unit)? = if (!moving && bitChord && !phone) ({ browsing = true }) else null
    val song = @Composable { big: Boolean ->
        Column(Modifier.fillMaxWidth(), horizontalAlignment = if (big) Alignment.Start else Alignment.CenterHorizontally) {
            T(n?.title ?: "Nothing playing", if (big) 34 else 24, weight = FontWeight.Bold, maxLines = 1)
            T(n?.artist ?: when {
                n != null -> " "
                phone -> "Connect your phone over Bluetooth, then press play on it"
                bitChord && !moving -> "Tap the magnifier to pick a song"
                else -> "Start music in any app"
            }, if (big) 19 else 16, Color(0xCCFFFFFF), maxLines = 1)
        }
    }
    val upNext = @Composable {
        // One quiet line: the next song. Tap for the rest.
        val next = n?.queue?.firstOrNull()
        if (!moving && n != null && n.queue.isNotEmpty()) Row(
            Modifier.fillMaxWidth().tap("Show up next") { showQueue = true }
                .clip(RoundedCornerShape(18.dp)).background(Color(0x1FFFFFFF)).padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            T("Up next", 13, C.dim, FontWeight.SemiBold)
            T(next?.title ?: "", 15, weight = FontWeight.Medium, maxLines = 1, modifier = Modifier.weight(1f))
            T("${n.queue.size}", 13, C.dim)
        }
    }
    Box(Modifier.fillMaxSize()) {
        PlayerBackdrop(art, base)
        Column(Modifier.fillMaxSize().padding(if (expanded) 22.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(if (expanded) Modifier.width(320.dp) else Modifier.weight(1f)) {
                    Tabs(listOf("This device", "Phone"), if (phone) 1 else 0) {
                        MediaRepo.switchSource(context.applicationContext, if (it == 1) "Phone" else "BitChord")
                    }
                }
                if (expanded) Spacer(Modifier.weight(1f))
                if (expanded && !moving && n != null) Btn(
                    "Lyrics", background = if (lyrics) LocalAccent.current else Color(0x1FFFFFFF),
                    color = if (lyrics) C.onAccent else C.text, height = 50.dp,
                ) { lyrics = !lyrics }
                if (search != null) IconBtn(Ic.search, "Search for music", size = 50.dp, background = Color(0x1FFFFFFF)) { search() }
                IconBtn(if (expanded) Ic.shrink else Ic.expand, if (expanded) "Minimize" else "Full screen",
                    size = 50.dp, background = Color(0x1FFFFFFF)) { toggle() }
            }
            if (!expanded) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    BigCover(art, min(maxHeight - 8.dp, maxWidth - 40.dp))
                }
                song(false)
                if (n != null) SongProgress(n, position)
                Transport(n?.playing == true)
                upNext()
                if (!moving && phone && n == null) Btn("Bluetooth", Modifier.fillMaxWidth(), height = 46.dp) { onConnect() }
            } else if (lyrics && !moving && n != null) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                    Column(Modifier.width(380.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            BigCover(art, min(maxHeight - 8.dp, maxWidth))
                        }
                        song(false)
                        SongProgress(n, position)
                        Transport(n.playing)
                    }
                    LyricsPane(n, position, Modifier.weight(1f).fillMaxHeight().padding(top = 12.dp))
                }
            } else {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                    BoxWithConstraints(Modifier.width(480.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        BigCover(art, min(maxHeight - 16.dp, maxWidth))
                    }
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)) {
                        song(true)
                        if (n != null) SongProgress(n, position)
                        Transport(n?.playing == true)
                        upNext()
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueView(n: NowPlaying, base: Color, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().background(base).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(start = 6.dp)) {
                T("Up next", 24, weight = FontWeight.SemiBold)
                T(n.sourceName ?: "Now playing", 13, C.dim, maxLines = 1)
            }
            IconBtn(Ic.close, "Back to the player", size = 56.dp, background = C.button, corner = 28.dp) { onClose() }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (n.queue.isEmpty()) item { T("Nothing queued", 15, C.dim) }
            items(n.queue) { track ->
                Row(
                    Modifier.fillMaxWidth().tap("Play ${track.title}") { MediaRepo.playQueueItem(track.id); onClose() }
                        .clip(RoundedCornerShape(18.dp)).background(C.tile).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Cover(track.art, null, track.artUri)
                    Column(Modifier.weight(1f)) {
                        T(track.title, 18, weight = FontWeight.Medium, maxLines = 1)
                        if (!track.subtitle.isNullOrBlank()) T(track.subtitle, 14, C.dim, maxLines = 1)
                    }
                }
            }
        }
        // What's playing stays in reach
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color(0x59000000)).padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                T(n.title ?: "Playing", 16, weight = FontWeight.SemiBold, maxLines = 1)
                T(n.artist ?: " ", 13, C.dim, maxLines = 1)
            }
            IconBtn(if (n.playing) Ic.pause else Ic.play, if (n.playing) "Pause" else "Play", background = Color.White, tint = C.dock) { MediaRepo.playPause() }
            IconBtn(Ic.next, "Next track") { MediaRepo.next() }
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

internal fun mmss(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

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
            val own = driveScreenFor(a.pkg)
            if (own != null) onInternalInDriveOS(own)
            else {
                if (a.pkg == Prefs.settings.value.projectionPackage) DriveState.projectionOpenedByUserAt = System.currentTimeMillis()
                if (!SystemInfo.launch(context, a.pkg)) context.toast("Can't open ${a.label}")
            }
        }
    }
}

/** The stock apps DriveOS has its own screen for. Matched by package name, so nothing else is caught. */
private fun driveScreenFor(pkg: String): Screen? = when (pkg) {
    "com.android.dialer", "com.google.android.dialer", "com.samsung.android.dialer",
    "com.android.contacts", "com.google.android.contacts", "com.samsung.android.app.contacts" -> Screen.PHONE
    "com.google.android.apps.maps", "com.waze" -> Screen.SEARCH
    else -> null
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
    if (w == null) {
        T("Waiting for GPS and internet.", 18, C.dim)
        return
    }
    val compact = carMoving()
    val alert by com.driveos.service.RouteWeather.ahead.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        Column(Modifier.weight(1.45f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            T(w.location, 25, weight = FontWeight.SemiBold, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Glyph(weatherIcon(w.code), 54.dp, Color(0xFFF5C04A))
                T(Fmt.temp(w.tempF, s), 42, weight = FontWeight.Bold)
                Column {
                    T(WeatherRepo.describe(w.code), 18, maxLines = 1)
                    T("Feels like " + Fmt.temp(w.feelsF, s), 15, C.dim)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat("High / low", "${Fmt.temp(w.highF, s)} / ${Fmt.temp(w.lowF, s)}", Modifier.weight(1f))
                Stat("Wind", "${Fmt.speed(w.windMph.toFloat(), s)} ${Fmt.speedUnit(s)} ${w.windDir}", Modifier.weight(1f))
                Stat("Precip.", "${w.rainPct}%", Modifier.weight(1f))
            }
            alert?.let { T("On route · ${it.kind} in ~${it.minutes} min", 17, C.amber, maxLines = 1) }
            T(if (compact) "Next 4 hours" else "Hourly forecast", 19, weight = FontWeight.Medium)
            var page by remember(w.updatedAt) { mutableStateOf(0) }
            val hours = if (compact) w.hourly.take(4) else w.hourly.drop(page * 6).take(6)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                hours.forEach { h ->
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(C.tile).padding(vertical = 9.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val hour = if (s.clock24) "%02d:00".format(h.hour)
                            else "${(h.hour + 11) % 12 + 1} " + if (h.hour < 12) "AM" else "PM"
                        T(hour, 14, C.dim)
                        Glyph(weatherIcon(h.code), 24.dp, LocalAccent.current)
                        T(Fmt.temp(h.tempF, s), 19, weight = FontWeight.SemiBold)
                        T("${h.rainPct}%", 14, C.dim)
                    }
                }
            }
            if (!compact) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Next 6 h", "7–12 h", "13–18 h", "19–24 h").forEachIndexed { i, label ->
                    Btn(label, Modifier.weight(1f), if (page == i) LocalAccent.current else C.button,
                        if (page == i) C.onAccent else C.text, 52.dp) { page = i }
                }
            }
            T("Open-Meteo · Updated " + DateFormat.getTimeFormat(context).format(Date(w.updatedAt)), 13, C.dim)
        }
        if (!compact) Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            T("7-day forecast", 24, weight = FontWeight.SemiBold)
            w.daily.forEach { d ->
                Row(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(14.dp)).background(C.tile)
                    .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    T(d.label, 16, modifier = Modifier.width(60.dp), maxLines = 1)
                    Glyph(weatherIcon(d.code), 26.dp, LocalAccent.current)
                    T(WeatherRepo.describe(d.code), 15, modifier = Modifier.weight(1f), maxLines = 1)
                    T("${d.rainPct}%", 15, C.dim)
                    T("${Fmt.temp(d.highF, s)} / ${Fmt.temp(d.lowF, s)}", 16)
                }
            }
        }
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
    val total by TripsRepo.liveMiles.collectAsStateWithLifecycle()

    val moving = carMoving()
    var selected by remember { mutableStateOf<com.driveos.data.Trip?>(null) }
    LaunchedEffect(moving) { if (moving) selected = null }
    val trip = selected
    if (!moving && trip != null) {
        TripReplay(trip,s) { selected = null }
        return
    }
    val price = context.gasPrice()
    fun cost(gallons: Double) = if (price > 0) "$%.2f".format(gallons * price) else "—"
    LaunchedEffect(s.mpg) { TripsRepo.refresh() }
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        Column(Modifier.width(396.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PanelTitle("Trips", VehicleMath.odometer(s, total)?.let { "Odometer  " + Fmt.dist(it, s, 0) })
            T(Fmt.dist(sum.today, s) + " today", 30, LocalAccent.current, FontWeight.SemiBold)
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
            listOf(Triple("This week", sum.week, sum.weekDriveSec),
                Triple("This month", sum.month, sum.monthDriveSec)).forEachIndexed { index, (label, miles, seconds) ->
                Tile(Modifier.fillMaxWidth()) {
                    PanelTitle(label, hm(seconds))
                    T("${Fmt.dist(miles, s)}   ·   ${cost(if (index == 0) sum.weekGallons else sum.monthGallons)}", 20, weight = FontWeight.SemiBold)
                }
            }
            ParkingDistance(s)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            var selection by rememberSaveable { mutableStateOf<String?>(null) }
            val day = selection?.let { LocalDate.parse(it) }
            var picking by remember { mutableStateOf(false) }
            LaunchedEffect(moving) { if (moving) picking = false }
            if (picking && !moving) {
                DisposableEffect(Unit) {
                    val initial = day ?: LocalDate.now()
                    val dialog = DatePickerDialog(context, android.R.style.Theme_Material_Dialog_Alert,
                        { _, y, m, d -> selection = LocalDate.of(y, m + 1, d).toString() },
                        initial.year, initial.monthValue - 1, initial.dayOfMonth)
                    dialog.datePicker.maxDate = System.currentTimeMillis()
                    dialog.setOnDismissListener { picking = false }
                    dialog.show()
                    onDispose { dialog.dismiss() }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                T("Drive history", 24, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (!moving) {
                    if (day != null) Btn("All trips", Modifier.width(110.dp), height = 54.dp) { selection = null }
                    Spacer(Modifier.width(8.dp))
                    Btn(day?.toString() ?: "Calendar", Modifier.width(158.dp), height = 54.dp) { picking = true }
                    Spacer(Modifier.width(8.dp))
                }
                if (!moving) Btn("Export all", Modifier.width(130.dp), height = 54.dp) {
                    scope.launch {
                        val where = withContext(Dispatchers.IO) { runCatching { saveTrips(context) }.getOrNull() }
                        context.toast(if (where != null) "Trips saved to $where" else "Couldn't save the file")
                    }
                }
            }
            if (moving) {
                T("Park to review individual drives.", 18, C.dim)
                return@Column
            }
            val history by produceState<List<com.driveos.data.Trip>?>(null, sum, day, s.mpg) {
                value = null
                value = withContext(Dispatchers.IO) { if (day == null) TripsRepo.all() else TripsRepo.onDay(day) }
            }
            val rows = history
            fun fuel(gal: Double) = "%.2f gal".format(gal)
            if (day != null && rows != null) {
                val gas = rows.sumOf { it.gallons }
                T(listOf(if (rows.size == 1) "1 trip" else "${rows.size} trips",
                    Fmt.dist(rows.sumOf { it.miles }, s), hm(rows.sumOf { it.elapsedSec }),
                    fuel(gas), cost(gas)).joinToString("   ·   "), 19, LocalAccent.current)
            }
            T("Tap a trip to replay. Older fuel estimates use current MPG. " +
                if (price > 0) "Costs at $%.3f/gal.".format(price) else "Set gas price in Vehicle.", 14, C.dim)
            TripLine(listOf("Departure", "Distance", "Duration", "Avg speed", "Est. fuel", "Est. cost"), true)
            if (rows == null) T("Loading drives…", 16, C.dim)
            else if (rows.isEmpty()) T(if (day == null) "Your first drive will appear here." else "No trips started on this date.", 16, C.dim)
            else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(rows, key = { it.id }) { t ->
                    val stamp = DateFormat.format(if (s.clock24) "MMM d, yyyy  HH:mm" else "MMM d, yyyy  h:mm a", Date(t.start))
                    val avg = if (t.movingSec == 0L) "—" else
                        Fmt.speed((t.miles * 3600 / t.movingSec).toFloat(), s) + " " + Fmt.speedUnit(s)
                    Box(Modifier.fillMaxWidth().tap("Review drive") { selected = t }) {
                        TripLine(listOf(stamp.toString(), Fmt.dist(t.miles, s), hm(t.elapsedSec), avg, fuel(t.gallons), cost(t.gallons)))
                    }
                }
            }
        }
    }
}

@Composable
private fun TripLine(fields: List<String>, header: Boolean = false) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
        .background(if (header) Color.Transparent else C.tile)
        .padding(horizontal = 16.dp, vertical = if (header) 2.dp else 20.dp)) {
        fields.forEachIndexed { i, field ->
            T(field, if (header) 14 else 16, if (header) C.dim else if (i == 4) LocalAccent.current else C.text,
                modifier = Modifier.weight(if (i == 0) 1.85f else 1f))
        }
    }
}

internal fun hm(sec: Long): String = if (sec >= 3600) "${sec / 3600} h ${sec / 60 % 60} min" else if (sec < 60) "$sec sec" else "${sec / 60} min"

/** Saves without opening a file app. Returns where it went. */
private fun saveTrips(c: android.content.Context): String {
    val name = "driveos-trips-" + java.text.SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date()) + ".csv"
    if (Build.VERSION.SDK_INT >= 29) {
        val v = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, "text/csv") }
        val uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
        c.contentResolver.openOutputStream(uri)!!.bufferedWriter().use { it.write(tripsCsv()) }
        return "Downloads/$name"
    }
    val f = java.io.File(c.getExternalFilesDir(null), name)
    f.writeText(tripsCsv())
    return f.path
}

private fun tripsCsv(): String {
    val f = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    return buildString {
        append("start,end,miles,driving_minutes,top_mph,elapsed_seconds,estimated_gallons\n")
        TripsRepo.all().forEach { t ->
            append("${f.format(Date(t.start))},${f.format(Date(t.end))},")
            append("%.2f,%.1f,%.0f,%d,%.4f\n".format(Locale.US, t.miles, t.movingSec / 60.0, t.maxMph, t.elapsedSec, t.gallons))
        }
    }
}
