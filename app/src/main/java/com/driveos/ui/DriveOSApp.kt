package com.driveos.ui

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.data.AppSettings
import com.driveos.data.DriveState
import com.driveos.data.MapUi
import com.driveos.data.Prefs
import com.driveos.data.TripsRepo
import com.driveos.data.VehicleMath
import com.driveos.service.SystemInfo
import com.driveos.service.WeatherRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Date
import kotlin.math.min
import kotlin.math.roundToInt

enum class Screen(val label: String, val icon: ImageVector) {
    TRIPS("Trips", Ic.trips),
    MAP("Map only", Ic.map),
    PHONE("Phone", Ic.phone),
    MUSIC("Music", Ic.music),
    PROJECTION("Android Auto and CarPlay", Ic.projection),
    BLUETOOTH("Bluetooth", Ic.bluetooth),
    APPS("Apps", Ic.apps),
    SETTINGS("Settings", Ic.settings),
    WEATHER("Weather", Ic.sun),
}

/** Miles, speed and temperature in the units picked in Settings. */
object Fmt {
    fun speed(mph: Float, s: AppSettings) = (if (s.metric) mph * 1.609344f else mph).roundToInt().toString()
    fun speedUnit(s: AppSettings) = if (s.metric) "km/h" else "mph"
    fun dist(mi: Double, s: AppSettings, digits: Int = 1) =
        "%,.${digits}f ${if (s.metric) "km" else "mi"}".format(if (s.metric) mi * 1.609344 else mi)
    fun temp(f: Int, s: AppSettings) = if (s.metric) "${((f - 32) / 1.8).roundToInt()}°" else "$f°"
}

/** Everything is laid out for 1280x720, then scaled to fit whatever screen the unit has. */
@Composable
fun DriveOSApp() {
    val s by Prefs.settings.collectAsStateWithLifecycle()
    BoxWithConstraints(Modifier.fillMaxSize().background(C.dock)) {
        val scale = min(constraints.maxWidth / 1280f, constraints.maxHeight / 720f).coerceAtLeast(0.4f)
        CompositionLocalProvider(
            LocalDensity provides Density(scale, 1f),
            LocalAccent provides Color(s.accent),
        ) { Home(s) }
    }
}

@Composable
private fun Home(s: AppSettings) {
    var screen by rememberSaveable { mutableStateOf(Screen.MUSIC) }
    var askLimit by remember { mutableStateOf(false) }

    // A launcher never closes on Back
    BackHandler(true) { if (askLimit) askLimit = false else screen = Screen.MUSIC }

    Box(Modifier.fillMaxSize()) {
        MapLayer(s, panelOpen = screen != Screen.MAP)

        TopBar(s, Modifier.align(Alignment.TopStart)) { screen = Screen.WEATHER }

        if (screen != Screen.SETTINGS) {
            Column(
                Modifier.padding(start = 16.dp, top = 60.dp).width(268.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DriveCard(s) { askLimit = true }
                if (s.showRange) RangeCard(s)
                if (s.showMpg) MpgCard(s)
            }
            MapButtons(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 96.dp))
            MapCredit(
                s,
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = if (screen == Screen.MAP) 16.dp else 452.dp, bottom = 88.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xCC0B0D10))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }

        when (screen) {
            Screen.MAP -> {}
            Screen.SETTINGS -> SettingsScreen(
                s, Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 60.dp, bottom = 94.dp),
            ) { screen = Screen.MUSIC }
            else -> Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 16.dp, top = 60.dp, bottom = 94.dp)
                    .width(420.dp)
                    .fillMaxSize()
                    .card()
                    .blockTouches()
                    .padding(20.dp),
            ) {
                when (screen) {
                    Screen.TRIPS -> TripsPanel(s)
                    Screen.PHONE -> PhonePanel()
                    Screen.PROJECTION -> ProjectionPanel(s)
                    Screen.BLUETOOTH -> BluetoothPanel()
                    Screen.APPS -> AppsPanel()
                    Screen.WEATHER -> WeatherPanel(s)
                    else -> MusicPanel()
                }
            }
        }

        Dock(screen, Modifier.align(Alignment.BottomStart)) { screen = it }

        if (askLimit) LimitPicker(s) { askLimit = false }
    }
}

@Composable
private fun TopBar(s: AppSettings, modifier: Modifier, onWeather: () -> Unit) {
    val context = LocalContext.current
    val weather by DriveState.weather.collectAsStateWithLifecycle()
    val sats by DriveState.satellites.collectAsStateWithLifecycle()
    val gpsOn by DriveState.gpsEnabled.collectAsStateWithLifecycle()
    val clock by produceState("", s.clock24) {
        while (true) {
            value = DateFormat.format(if (s.clock24) "H:mm" else "h:mm a", Date()).toString()
            delay(1000)
        }
    }
    val status by produceState(false to null as String?) {
        while (true) {
            value = withContext(Dispatchers.IO) { SystemInfo.online(context) to SystemInfo.connectedPhoneName(context) }
            delay(5000)
        }
    }

    Row(
        modifier.fillMaxWidth().height(50.dp).background(Color(0xD10B0D10)).padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        T(clock, 18, weight = FontWeight.SemiBold)
        Row(
            Modifier
                .height(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(C.tile)
                .clickable(onClick = onWeather)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val w = weather
            Glyph(weatherIcon(w?.code ?: 0), 20.dp, Color(0xFFF5C04A))
            if (w == null) T("Weather loading", 15, C.dim) else {
                T(Fmt.temp(w.tempF, s), 15, weight = FontWeight.Medium)
                T("${WeatherRepo.describe(w.code)} · H ${Fmt.temp(w.highF, s)} L ${Fmt.temp(w.lowF, s)}", 15, C.dim)
            }
        }
        Spacer(Modifier.weight(1f))
        if (s.statusIcons) {
            val (online, phone) = status
            StatusItem(Ic.bluetooth, phone ?: "No phone", phone != null)
            StatusItem(Ic.pin, if (gpsOn) "GPS $sats sats" else "GPS off", gpsOn && sats > 0)
            StatusItem(Ic.wifi, if (online) "Online" else "Offline", online)
        }
    }
}

@Composable
private fun StatusItem(icon: ImageVector, text: String, ok: Boolean) {
    val c = if (ok) Color(0xFFD5DAE0) else C.dim
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Glyph(icon, 18.dp, c)
        T(text, 15, c, maxLines = 1)
    }
}

@Composable
private fun DriveCard(s: AppSettings, onSetLimit: () -> Unit) {
    val fix by DriveState.fix.collectAsStateWithLifecycle()
    val limit by DriveState.speedLimitMph.collectAsStateWithLifecycle()
    val road by DriveState.roadName.collectAsStateWithLifecycle()
    val over by DriveState.overLimit.collectAsStateWithLifecycle()
    val f = fix

    Column(
        Modifier.fillMaxWidth().card().blockTouches().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text(
                    if (f == null) "--" else Fmt.speed(f.mph, s),
                    color = if (over) C.red else C.text,
                    fontSize = 78.sp, lineHeight = 78.sp, fontWeight = FontWeight.Bold, letterSpacing = (-2).sp,
                )
                T(Fmt.speedUnit(s), 14, C.dim, FontWeight.Medium)
            }
            if (s.showSign) LimitSign(limit, over, s, onSetLimit)
        }
        val lim = limit
        if (over && lim != null && f != null) {
            T(
                "Over the limit by ${Fmt.speed(f.mph - lim, s)} ${Fmt.speedUnit(s)}", 14, Color(0xFFFFB3AC), FontWeight.SemiBold,
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF4A1714)).padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        InfoRow("Road", road ?: "--")
        InfoRow("Heading", if (f != null && f.hasBearing) WeatherRepo.compass(f.bearing) else "--")
        InfoRow("GPS accuracy", if (f == null) "Searching" else "±${f.accuracy.roundToInt()} m")
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        T(label, 14, C.dim)
        T(value, 14, modifier = Modifier.weight(1f), align = TextAlign.End, maxLines = 1)
    }
}

/** US speed limit sign. Tap it to set or correct the limit for this road. */
@Composable
private fun LimitSign(limit: Int?, over: Boolean, s: AppSettings, onClick: () -> Unit) {
    val ink = if (limit == null) Color(0xFF5E6771) else C.dock
    Column(
        Modifier
            .size(width = 68.dp, height = 86.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (limit == null) Color(0xFFD5DAE0) else Color.White)
            .border(if (over) 5.dp else 3.dp, if (over) C.red else ink, RoundedCornerShape(8.dp))
            .clickable(onClickLabel = "Set speed limit for this road", onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        T("SPEED\nLIMIT", 11, ink, FontWeight.Bold, align = TextAlign.Center)
        T(limit?.let { Fmt.speed(it.toFloat(), s) } ?: "--", 28, ink, FontWeight.Bold)
    }
}

@Composable
private fun RangeCard(s: AppSettings) {
    val summary by TripsRepo.summary.collectAsStateWithLifecycle()
    val total = summary.totalMiles
    val known = s.fillTotal >= 0f
    val range = VehicleMath.rangeMiles(s, total)
    val gal = VehicleMath.gallonsLeft(s, total)
    val low = known && s.lowFuelAlert && range < 40

    Column(
        Modifier.fillMaxWidth().card().blockTouches().padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        T(if (low) "Low fuel · estimate" else "Est. range", 14, if (low) C.amber else C.dim)
        T(if (known) Fmt.dist(range, s, 0) else "--", 30, if (low) C.amber else C.text, FontWeight.Bold)
        if (known) {
            Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFF2C333B))) {
                val part = if (s.tankGal > 0f) (gal / s.tankGal).toFloat().coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth(part).height(8.dp).background(if (low) C.amber else C.green))
            }
            T("%.1f of %.1f gal".format(gal, s.tankGal), 13, C.dim)
        } else T("Fill the tank, then tap below to start", 13, C.dim)
        Btn("I just filled up", Modifier.fillMaxWidth(), height = 44.dp) {
            Prefs.update { it.copy(fillTotal = TripsRepo.totalMiles.toFloat()) }
        }
    }
}

/** What the car gets per gallon, as typed in Settings > Vehicle. */
@Composable
private fun MpgCard(s: AppSettings) {
    Row(
        Modifier.fillMaxWidth().card().blockTouches().padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T("Gas mileage", 14, C.dim, modifier = Modifier.weight(1f))
        T("%.1f mpg".format(s.mpg), 18, weight = FontWeight.SemiBold)
    }
}

@Composable
private fun MapButtons(modifier: Modifier) {
    val context = LocalContext.current
    val muted by DriveState.alertsMuted.collectAsStateWithLifecycle()
    val follow by MapUi.follow.collectAsStateWithLifecycle()
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        IconBtn(Ic.target, "Recenter on car", tint = if (follow) LocalAccent.current else C.text) { MapUi.follow.value = true }
        IconBtn(Ic.search, "Search in navigation app") {
            val f = DriveState.fix.value
            val at = if (f == null) "0,0" else "${f.lat},${f.lon}"
            context.open(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$at?q=")), "Install Google Maps or Waze to navigate")
        }
        IconBtn(
            if (muted) Ic.muted else Ic.sound,
            if (muted) "Unmute speed alerts" else "Mute speed alerts",
            tint = if (muted) C.red else C.text,
        ) { DriveState.alertsMuted.value = !muted }
    }
}

@Composable
private fun Dock(current: Screen, modifier: Modifier, onPick: (Screen) -> Unit) {
    val context = LocalContext.current
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    var vol by remember { mutableStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC)) }
    fun step(dir: Int) {
        try { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0) } catch (_: SecurityException) {}
        vol = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
    }
    Row(
        modifier.fillMaxWidth().height(80.dp).background(C.dock).blockTouches().padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Screen.entries.filter { it != Screen.WEATHER }.forEach { sc ->
            val on = sc == current
            IconBtn(
                sc.icon, sc.label, Modifier.width(76.dp), size = 60.dp, iconSize = 28.dp,
                background = if (on) LocalAccent.current else C.dock,
                tint = if (on) C.onAccent else C.text,
            ) { onPick(sc) }
        }
        Spacer(Modifier.weight(1f))
        Btn("−", Modifier.size(56.dp), C.dock) { step(AudioManager.ADJUST_LOWER) }
        Column(Modifier.width(64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            T("Volume", 12, C.dim)
            T("$vol", 16)
        }
        Btn("+", Modifier.size(56.dp), C.dock) { step(AudioManager.ADJUST_RAISE) }
    }
}

/** Set the speed limit by hand for roads OpenStreetMap doesn't know. Saved per road. */
@Composable
private fun LimitPicker(s: AppSettings, onClose: () -> Unit) {
    val way by DriveState.wayId.collectAsStateWithLifecycle()
    val road by DriveState.roadName.collectAsStateWithLifecycle()
    Box(
        Modifier.fillMaxSize().background(Color(0x99000000)).clickable(onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.width(560.dp).card().blockTouches().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            T("Speed limit for ${road ?: "this road"}", 20, weight = FontWeight.SemiBold)
            val id = way
            if (id == null) {
                T("DriveOS can't tell which road you're on yet. It needs GPS and internet first.", 15, C.dim)
            } else {
                (15..85 step 5).chunked(5).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { mph ->
                            Btn(Fmt.speed(mph.toFloat(), s), Modifier.weight(1f), height = 56.dp) {
                                Prefs.setLimitOverride(id, mph)
                                DriveState.speedLimitMph.value = mph
                                onClose()
                            }
                        }
                    }
                }
                Btn("Use the map's limit", Modifier.fillMaxWidth()) { Prefs.setLimitOverride(id, null); onClose() }
            }
            Btn("Cancel", Modifier.fillMaxWidth(), C.panel) { onClose() }
        }
    }
}
