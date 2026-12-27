package com.driveos.ui

import androidx.compose.runtime.LaunchedEffect
import com.driveos.service.NavRepo
import com.driveos.service.PhoneRepo
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Brush
import android.content.Context
import android.media.AudioManager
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
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.zIndex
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
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import kotlin.math.min
import kotlin.math.roundToInt

enum class Screen(val label: String, val icon: ImageVector) {
    SEARCH("Navigate", Ic.search),
    TRIPS("Trips", Ic.trips),
    MAP("Map only", Ic.map),
    PHONE("Phone", Ic.phone),
    MUSIC("Music", Ic.music),
    PROJECTION("Android Auto and CarPlay", Ic.projection),
    CONNECT("Bluetooth and Wi-Fi", Ic.bluetooth),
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
    var booting by rememberSaveable { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        delay(720)
        booting = false
    }

    // A launcher never closes on Back
    BackHandler(true) { if (askLimit) askLimit = false else screen = Screen.MUSIC }

    Box(Modifier.fillMaxSize()) {
        MapLayer(s, panelOpen = screen != Screen.MAP)

        TopBar(s, Modifier.align(Alignment.TopStart)) { screen = it }

        AnimatedVisibility(screen != Screen.SETTINGS, enter = fadeIn(tween(220)), exit = fadeOut(tween(160))) {
            Box(Modifier.fillMaxSize()) {
                Column(
                    Modifier.padding(start = 16.dp, top = 64.dp).width(276.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DriveCard(s) { askLimit = true }
                    if (s.showRange || s.showMpg) GasCard(s)
                }
                MapButtons(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 96.dp))
                MapCredit(
                    s,
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = if (screen == Screen.MAP) 16.dp else 452.dp, bottom = 88.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xA60B0D10))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }

        // Right panel slides in, and its content cross-fades between screens
        val side = screen != Screen.MAP && screen != Screen.SETTINGS
        var lastPanel by remember { mutableStateOf(Screen.MUSIC) }
        val panel = if (side) screen else lastPanel
        SideEffect { lastPanel = panel }
        AnimatedVisibility(
            side,
            Modifier.align(Alignment.TopEnd),
            enter = slideInHorizontally(spring(0.9f, 380f)) { it / 3 } + fadeIn(tween(220)),
            exit = slideOutHorizontally(tween(200)) { it / 3 } + fadeOut(tween(180)),
        ) {
            Box(
                Modifier
                    .padding(end = 16.dp, top = 64.dp, bottom = 94.dp)
                    .width(420.dp).fillMaxHeight()
                    .card().blockTouches(),
            ) {
                AnimatedContent(
                    panel,
                    transitionSpec = {
                        (fadeIn(tween(240, 60)) + slideInVertically(tween(260)) { it / 24 }) togetherWith fadeOut(tween(110))
                    },
                    label = "panel",
                ) { p ->
                    if (p == Screen.MUSIC) MusicPanel() else {
                        val tint = if (p == Screen.WEATHER) Color(0x664A7FC0) else Color.Transparent
                        Box(
                            Modifier.fillMaxSize()
                                .background(Brush.verticalGradient(listOf(tint, Color.Transparent)))
                                .padding(22.dp),
                        ) {
                            when (p) {
                                Screen.TRIPS -> TripsPanel(s)
                                Screen.PHONE -> PhonePanel()
                                Screen.PROJECTION -> ProjectionPanel(s)
                                Screen.CONNECT -> ConnectPanel()
                                Screen.SEARCH -> NavPanel(s) { screen = Screen.MAP }
                                Screen.BLUETOOTH -> BluetoothPanel()
                                Screen.APPS -> AppsPanel { screen = it }
                                else -> WeatherPanel(s)
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            screen == Screen.SETTINGS,
            enter = fadeIn(tween(220)) + scaleIn(spring(0.9f, 400f), initialScale = 0.96f),
            exit = fadeOut(tween(160)),
        ) {
            SettingsScreen(s, Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 64.dp, bottom = 94.dp)) {
                screen = Screen.MUSIC
            }
        }

        Dock(screen, Modifier.align(Alignment.BottomStart)) { screen = it }

        val nav by NavRepo.nav.collectAsStateWithLifecycle()
        nav?.let { n ->
            if (screen != Screen.SETTINGS) NavCard(n, s, Modifier.padding(start = 308.dp, top = 64.dp).width(520.dp))
        }
        val call by PhoneRepo.call.collectAsStateWithLifecycle()
        call?.let { CallCard(it, Modifier.align(Alignment.TopEnd).padding(end = 16.dp, top = 64.dp, bottom = 94.dp).width(420.dp).fillMaxHeight()) }
        val dial by PhoneRepo.dialRequest.collectAsStateWithLifecycle()
        LaunchedEffect(dial) { if (dial != null) screen = Screen.PHONE }

        if (askLimit) LimitPicker(s) { askLimit = false }

        AnimatedVisibility(
            booting,
            Modifier.fillMaxSize().zIndex(10f),
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(420)),
        ) {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF182B46), C.dock),
                        radius = 880f,
                    ),
                ),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    T("DRIVEOS", 32, weight = FontWeight.Bold, align = TextAlign.Center)
                    T("CONNECTED DRIVE", 12, LocalAccent.current, FontWeight.SemiBold, align = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun TopBar(s: AppSettings, modifier: Modifier, onOpen: (Screen) -> Unit) {
    val context = LocalContext.current
    val weather by DriveState.weather.collectAsStateWithLifecycle()
    val sats by DriveState.satellites.collectAsStateWithLifecycle()
    val gpsOn by DriveState.gpsEnabled.collectAsStateWithLifecycle()
    var clock by remember(s.clock24) {
        mutableStateOf(DateFormat.format(if (s.clock24) "H:mm" else "h:mm a", Date()).toString())
    }
    LaunchedEffect(s.clock24) {
        while (true) {
            clock = DateFormat.format(if (s.clock24) "H:mm" else "h:mm a", Date()).toString()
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
        modifier.fillMaxWidth()
            .background(Brush.verticalGradient(0f to Color(0xF006080A), 0.6f to Color(0xC406080A), 1f to Color.Transparent))
            .padding(start = 28.dp, end = 28.dp, top = 8.dp, bottom = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        T(clock, 18, weight = FontWeight.SemiBold)
        Row(
            Modifier
                .height(44.dp)
                .tap(onClick = { onOpen(Screen.WEATHER) })
                .clip(CircleShape)
                .background(C.button)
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
            StatusItem(Ic.bluetooth, phone ?: "No phone", phone != null) { onOpen(Screen.CONNECT) }
            StatusItem(Ic.pin, if (gpsOn) "GPS $sats sats" else "GPS off", gpsOn && sats > 0) { onOpen(Screen.MAP) }
            StatusItem(Ic.wifi, if (online) "Online" else "Offline", online) { onOpen(Screen.CONNECT) }
        }
    }
}

@Composable
private fun StatusItem(icon: ImageVector, text: String, ok: Boolean, onClick: () -> Unit) {
    val c = if (ok) Color(0xFFE6E9EC) else Color(0xFFBCC4CD)
    Row(Modifier.height(44.dp).tap(onClick = onClick), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
    val speedColor by animateColorAsState(if (over) C.red else C.text, tween(300), label = "speed")

    Column(
        Modifier.fillMaxWidth().card().blockTouches().padding(horizontal = 22.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            T("LIVE DRIVE", 11, LocalAccent.current, FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            T(if (f == null) "WAITING FOR GPS" else "GPS CONNECTED", 11, if (f == null) C.dim else C.green, FontWeight.Medium)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text(
                    if (f == null) "--" else Fmt.speed(f.mph, s),
                    color = speedColor,
                    fontSize = 80.sp, lineHeight = 80.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-4).sp,
                    style = BaseText,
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

/** Miles left and gas mileage. Each part has its own switch in Settings > Vehicle. */
@Composable
private fun GasCard(s: AppSettings) {
    val summary by TripsRepo.summary.collectAsStateWithLifecycle()
    val total = summary.totalMiles
    val known = s.fillTotal >= 0f
    val range = VehicleMath.rangeMiles(s, total)
    val gal = VehicleMath.gallonsLeft(s, total)
    val low = known && s.showRange && s.lowFuelAlert && range < 40

    Column(
        Modifier.fillMaxWidth().card().blockTouches().padding(horizontal = 22.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            if (s.showRange) Column(Modifier.weight(1f)) {
                T(if (low) "Low fuel" else "Miles left", 13, if (low) C.amber else C.dim)
                T(if (known) "~" + Fmt.dist(range, s, 0) else "--", 28, if (low) C.amber else C.text, FontWeight.SemiBold)
            }
            if (s.showMpg) Column(horizontalAlignment = if (s.showRange) Alignment.End else Alignment.Start) {
                T("Gas mileage", 13, C.dim)
                T("%.0f mpg".format(s.mpg), if (s.showRange) 18 else 28, weight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 3.dp))
            }
        }
        if (s.showRange) {
            if (known) {
                val part = if (s.tankGal > 0f) (gal / s.tankGal).toFloat().coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Color(0x24FFFFFF))) {
                    Box(Modifier.fillMaxWidth(part).fillMaxHeight().clip(CircleShape).background(if (low) C.amber else C.green))
                }
            } else T("Fill the tank, then tap below to start", 13, C.dim)
            Btn("I just filled up", Modifier.fillMaxWidth(), height = 44.dp) {
                Prefs.update { it.copy(fillTotal = TripsRepo.totalMiles.toFloat()) }
            }
        }
    }
}

private data class DestinationSuggestion(val title: String, val subtitle: String, val lat: Double, val lon: Double)

private suspend fun findDestinations(query: String): List<DestinationSuggestion> = withContext(Dispatchers.IO) {
    if (query.trim().length < 2) return@withContext emptyList()
    val encoded = URLEncoder.encode(query.trim(), "UTF-8")
    val url = URL("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=5&addressdetails=1&q=$encoded")
    val conn = (url.openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = 4_000
        readTimeout = 4_000
        setRequestProperty("Accept", "application/json")
        setRequestProperty("User-Agent", "DriveOS/0.1 (destination search)")
    }
    try {
        if (conn.responseCode !in 200..299) return@withContext emptyList()
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val json = JSONArray(body)
        buildList {
            for (i in 0 until json.length()) {
                val item = json.getJSONObject(i)
                add(DestinationSuggestion(
                    title = item.optString("display_name").substringBefore(","),
                    subtitle = item.optString("display_name"),
                    lat = item.optDouble("lat"),
                    lon = item.optDouble("lon"),
                ))
            }
        }
    } catch (_: Exception) {
        emptyList()
    } finally {
        conn.disconnect()
    }
}

@Composable
private fun DestinationSearch(onClose: () -> Unit) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var suggestions by remember { mutableStateOf(emptyList<DestinationSuggestion>()) }
    var loading by remember { mutableStateOf(false) }

    LaunchedEffect(query) {
        if (query.trim().length < 2) {
            suggestions = emptyList()
            loading = false
        } else {
            delay(350)
            loading = true
            suggestions = findDestinations(query)
            loading = false
        }
    }

    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
            .background(Color(0xF20B1016), RoundedCornerShape(22.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { T("Search a place or address", 15, C.dim) },
                leadingIcon = { Icon(Ic.search, null, tint = LocalAccent.current) },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedTextColor = C.text,
                    unfocusedTextColor = C.text,
                    cursorColor = LocalAccent.current,
                    focusedIndicatorColor = LocalAccent.current,
                    unfocusedIndicatorColor = Color(0x406E7A86),
                ),
            )
            Spacer(Modifier.width(8.dp))
            IconBtn(Ic.back, "Close search", tint = C.text) { onClose() }
        }
        if (loading) T("Finding places…", 13, C.dim, modifier = Modifier.padding(horizontal = 8.dp))
        suggestions.forEach { place ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable {
                    val uri = Uri.parse("geo:${place.lat},${place.lon}")
                    context.open(Intent(Intent.ACTION_VIEW, uri), "No navigation app is installed")
                    onClose()
                }.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Ic.target, null, tint = LocalAccent.current, modifier = Modifier.size(22.dp))
                Column(Modifier.padding(start = 10.dp)) {
                    T(place.title, 15, C.text, FontWeight.SemiBold)
                    T(place.subtitle, 12, C.dim, maxLines = 1)
                }
            }
        }
        if (query.length >= 2 && !loading && suggestions.isEmpty()) {
            T("No exact match. Try a street, city, or ZIP code.", 13, C.dim, modifier = Modifier.padding(horizontal = 8.dp))
        }
        T("Search powered by OpenStreetMap Nominatim", 11, C.dim, modifier = Modifier.padding(horizontal = 8.dp))
    }
}

@Composable
private fun MapButtons(modifier: Modifier) {
    val muted by DriveState.alertsMuted.collectAsStateWithLifecycle()
    val follow by MapUi.follow.collectAsStateWithLifecycle()
    var searching by rememberSaveable { mutableStateOf(false) }
    if (searching) {
        DestinationSearch { searching = false }
        return
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        IconBtn(Ic.target, "Recenter on car", glass = true, tint = if (follow) LocalAccent.current else C.text) { MapUi.follow.value = true }
        listOf(Triple(Ic.plus, "Zoom in", 0.5f), Triple(Ic.minus, "Zoom out", -0.5f)).forEach { (icon, label, step) ->
            IconBtn(icon, label, glass = true) {
                MapUi.follow.value = true
                Prefs.update { it.copy(mapZoom = (it.mapZoom + step).coerceIn(-4f, 2f)) }
            }
        }
        IconBtn(Ic.search, "Search in navigation app", glass = true) {
            searching = true
        }
        IconBtn(
            if (muted) Ic.muted else Ic.sound,
            if (muted) "Unmute speed alerts" else "Mute speed alerts",
            tint = if (muted) C.red else C.text, glass = true,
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
        modifier.fillMaxWidth()
            .background(Brush.verticalGradient(0f to Color.Transparent, 0.32f to Color(0xD906080A), 1f to Color(0xFA06080A)))
            .padding(top = 32.dp)
            .height(80.dp).blockTouches().padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Screen.entries.filter { it != Screen.WEATHER }.forEach { sc ->
            val on = sc == current
            val bg by animateColorAsState(if (on) Color(0x2EFFFFFF) else Color.Transparent, tween(220), label = "dock")
            val fg by animateColorAsState(if (on) LocalAccent.current else Color(0xFFDDE2E7), tween(220), label = "dockIcon")
            IconBtn(
                sc.icon, sc.label, Modifier.width(76.dp), size = 60.dp, iconSize = 28.dp,
                background = bg, tint = fg,
            ) { onPick(sc) }
        }
        Spacer(Modifier.weight(1f))
        Btn("−", Modifier.size(56.dp), Color.Transparent) { step(AudioManager.ADJUST_LOWER) }
        Column(Modifier.width(64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            T("Volume", 12, C.dim)
            T("$vol", 16)
        }
        Btn("+", Modifier.size(56.dp), Color.Transparent) { step(AudioManager.ADJUST_RAISE) }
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
