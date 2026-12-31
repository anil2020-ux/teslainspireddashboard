package com.driveos.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.LinearEasing
import com.driveos.service.Updater
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.driveos.data.Drivers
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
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
import com.driveos.service.MapAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Date
import kotlin.math.min
import kotlin.math.roundToInt

enum class Screen(val label: String, val icon: ImageVector) {
    SEARCH("Navigate", Ic.search),
    TRIPS("Trips", Ic.trips),
    MAP("Map only", Ic.map),
    PHONE("Phone", Ic.phone),
    SHARE("Share my drive", Ic.share),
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
        ) { Home(s); HomeGlow() }
    }
}

@Composable
private fun Home(s: AppSettings) {
    var screen by rememberSaveable { mutableStateOf(Screen.MUSIC) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val movingNow = carMoving()
    LaunchedEffect(movingNow) {
        if (movingNow) com.driveos.service.DriveMoments.departure.value = null
    }
    val wide = (screen == Screen.WEATHER && !movingNow) || screen == Screen.TRIPS || (expanded && screen == Screen.MUSIC)
    LaunchedEffect(screen) { if (screen != Screen.MUSIC) expanded = false }
    var askLimit by remember { mutableStateOf(false) }
    var booting by rememberSaveable { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        delay(720)
        booting = false
    }

    // A launcher never closes on Back
    val nav by NavRepo.nav.collectAsStateWithLifecycle()
    val selectedPin by MapAddress.selected.collectAsStateWithLifecycle()
    LaunchedEffect(selectedPin) { if (selectedPin != null) screen = Screen.MAP }
    LaunchedEffect(screen,movingNow) {
        if (movingNow || screen != Screen.MAP) MapAddress.selected.value = null
    }
    val asking by Drivers.asking.collectAsStateWithLifecycle()
    val previewing by NavRepo.preview.collectAsStateWithLifecycle()
    LaunchedEffect(previewing?.dest) { if (previewing != null) screen = Screen.MAP }
    BackHandler(true) { if (asking) Drivers.asking.value = false else if (askLimit) askLimit = false else { expanded = false; screen = Screen.MUSIC } }

    Box(Modifier.fillMaxSize()) {
        MapLayer(s, panelOpen = screen != Screen.MAP, navigating = nav != null)

        TopBar(s, Modifier.align(Alignment.TopStart)) { screen = it }

        AnimatedVisibility(screen != Screen.SETTINGS, enter = fadeIn(tween(220)), exit = fadeOut(tween(160))) {
            Box(Modifier.fillMaxSize()) {
                val n = nav
                val clean = cleanDriving()
                val pv by NavRepo.preview.collectAsStateWithLifecycle()
                val quicker by NavRepo.faster.collectAsStateWithLifecycle()
                val rightEdge = if (screen == Screen.MAP) 16.dp else 452.dp
                val choosing = pv
                // Driving, navigating and route picking fade into each other. The last values are kept while fading out.
                var lastNav by remember { mutableStateOf(n) }
                var lastChoosing by remember { mutableStateOf(choosing) }
                SideEffect { if (n != null) lastNav = n; if (choosing != null) lastChoosing = choosing }
                AnimatedContent(
                    if (choosing != null) 2 else if (n != null) 1 else 0,
                    Modifier.fillMaxSize(),
                    transitionSpec = { (fadeIn(tween(280, 80)) + slideInHorizontally(tween(320)) { -it / 40 }) togetherWith fadeOut(tween(160)) },
                    label = "cards",
                ) { mode ->
                    Box(Modifier.fillMaxSize()) {
                        val pick = choosing ?: lastChoosing
                        val route = n ?: lastNav
                        if (mode == 2 && pick != null) {
                            // Picking a route: the choices on the left, all of them drawn on the map
                            RouteChooser(pick, s, Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 64.dp, bottom = 96.dp).width(396.dp).fillMaxHeight())
                            SpeedCluster(s, Modifier.align(Alignment.TopEnd).padding(end = rightEdge, top = 64.dp)) { askLimit = true }
                        } else if (mode == 1 && route != null) {
                            // Following a route: next turn top left, arrival bottom left, speed top right
                            Compact(Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 64.dp)) { NavGuide(route, s, Modifier.width(396.dp)) }
                            Compact(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 96.dp)) { ArrivalCard(route, s, Modifier.width(396.dp)) }
                            SpeedCluster(s, Modifier.align(Alignment.TopEnd).padding(end = rightEdge, top = 64.dp)) { askLimit = true }
                        } else if (mode == 0) {
                            DriveCard(s, Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 96.dp).width(304.dp)) { askLimit = true }
                        }
                    }
                }
                if (choosing == null) {
                    val offer = quicker
                    // Above the arrival card while navigating, top left otherwise
                    val above = if (n != null) Modifier.align(Alignment.BottomStart).padding(bottom = 96.dp + ((if (s.showOdo) 200.dp else 136.dp) + (if (s.showRange || s.showMpg) 40.dp else 0.dp)) * NAV_SCALE) else Modifier.align(Alignment.TopStart).padding(top = 64.dp)
                    if (offer != null && n != null) Compact(above.padding(start = 16.dp)) { FasterCard(offer, Modifier.width(396.dp)) }
                    else GasSuggestion(s, above)
                    // In the drive view the car is in the middle, so these cards move off to the right
                    val spot = if (s.driverView && screen == Screen.MAP) Modifier.align(Alignment.BottomEnd).padding(end = rightEdge + 76.dp, bottom = 100.dp)
                        else Modifier.align(Alignment.BottomStart).padding(start = if (n != null) 340.dp else 426.dp, bottom = 100.dp)
                    if (!wide) RouteTools(n, s, spot.width(286.dp)) { screen = Screen.SEARCH }
                    MapButtons(clean, Modifier.align(Alignment.BottomEnd).padding(end = rightEdge, bottom = 118.dp)) { screen = Screen.SEARCH }
                }
                if (screen == Screen.MAP && !movingNow && choosing == null) selectedPin?.let {
                    MapAddressCard(it,Modifier.align(Alignment.BottomCenter).padding(bottom = 104.dp).width(404.dp))
                }
                MapCredit(
                    s,
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = if (screen == Screen.MAP) 8.dp else 444.dp, bottom = 86.dp),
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
                    .then(if (wide) Modifier.fillMaxWidth().padding(start = 16.dp) else Modifier.width(420.dp))
                    .fillMaxHeight().card().blockTouches(),
            ) {
                AnimatedContent(
                    panel,
                    transitionSpec = {
                        (fadeIn(tween(240, 60)) + slideInVertically(tween(260)) { it / 24 }) togetherWith fadeOut(tween(110))
                    },
                    label = "panel",
                ) { p ->
                    if (p == Screen.MUSIC) MusicPanel(expanded, { expanded = !expanded }) { screen = Screen.CONNECT } else {
                        val tint = if (p == Screen.WEATHER) Color(0x664A7FC0) else Color.Transparent
                        Box(
                            Modifier.fillMaxSize()
                                .background(Brush.verticalGradient(listOf(tint, Color.Transparent)))
                                .padding(22.dp),
                        ) {
                            if (movingNow && (p == Screen.CONNECT || p == Screen.APPS || p == Screen.PROJECTION)) {
                                T("Park to open ${p.label}", 18, C.dim)
                            } else when (p) {
                                Screen.TRIPS -> TripsPanel(s)
                                Screen.PHONE -> PhonePanel()
                                Screen.SHARE -> SharePanel()
                                Screen.PROJECTION -> ProjectionPanel(s)
                                Screen.CONNECT -> ConnectPanel()
                                Screen.SEARCH -> NavPanel(s, onStarted = { screen = Screen.MAP }, onMusic = { screen = Screen.MUSIC })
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
            if (movingNow && !s.driveTesting) Box(Modifier.fillMaxSize().padding(100.dp).card().blockTouches(), contentAlignment = Alignment.Center) {
                Btn("Park to change settings  ·  Back", height = 64.dp) { screen = Screen.MUSIC }
            } else SettingsScreen(s, Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 64.dp, bottom = 94.dp)) {
                screen = Screen.MUSIC
            }
        }

        Dock(screen, Modifier.align(Alignment.BottomStart)) {
            expanded = it == Screen.MUSIC && !(screen == Screen.MUSIC && expanded)
            screen = it
        }

        val call by PhoneRepo.call.collectAsStateWithLifecycle()
        call?.let { CallCard(it, Modifier.align(Alignment.TopEnd).padding(end = 16.dp, top = 64.dp, bottom = 94.dp).width(420.dp).fillMaxHeight()) }
        val dial by PhoneRepo.dialRequest.collectAsStateWithLifecycle()
        LaunchedEffect(dial) { if (dial != null) screen = Screen.PHONE }

        if (askLimit) LimitPicker(s) { askLimit = false }
        if (call == null) ShareRequest(Modifier.align(Alignment.TopCenter).padding(top = 70.dp))

        AnimatedVisibility(asking && call == null, enter = fadeIn(tween(200)), exit = fadeOut(tween(350))) { DriverPicker() }

        if (!movingNow && call == null && !asking) MomentsOverlay()

        var gpsAsked by remember { mutableStateOf(Prefs.car("gpsAsked", "") == "yes") }
        if (!gpsAsked && !movingNow && call == null && !asking) {
            val context = LocalContext.current
            val phones = remember { listOf(com.driveos.service.BtDevice("Anil's phone", "00:11:22:33:44:55", true)) }
            if (phones.isNotEmpty()) GpsChoice(phones) { gpsAsked = true }
        }

        // Never cover the map with an update while the car is moving
        val updating by Updater.showing.collectAsStateWithLifecycle()
        val moving by remember { DriveState.fix.map { (it?.mph ?: 0f) > 5f }.distinctUntilChanged() }.collectAsStateWithLifecycle(false)
        AnimatedVisibility(updating && !asking && (!moving || s.driveTesting) && call == null, enter = fadeIn(tween(220)), exit = fadeOut(tween(200))) { UpdateDialog() }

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

/** How big the route cards are next to the rest of the screen, so the map keeps most of it. */
private const val NAV_SCALE = 0.82f

/** Draws [content] smaller all over: text, icons and spacing together. */
@Composable
private fun Compact(modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier) {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density * NAV_SCALE, d.fontScale)) { content() }
    }
}

/** True while the car is rolling and the driver hasn't just tapped for the extra controls. */
@Composable
private fun cleanDriving(): Boolean {
    var moving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        var slow = 0
        while (true) {
            val mph = DriveState.fix.value?.mph ?: 0f
            // Wait a while before calling it stopped, so stop signs don't make the screen jump
            slow = if (mph < 2f) slow + 1 else 0
            if (mph > 5f) moving = true else if (slow >= 8) moving = false
            delay(1000)
        }
    }
    val peek by MapUi.peek.collectAsStateWithLifecycle()
    var peeking by remember { mutableStateOf(false) }
    LaunchedEffect(peek) {
        if (peek > 0) { peeking = true; delay(8000); peeking = false }
    }
    return moving && !peeking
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
            .background(Brush.verticalGradient(0f to Color(0xF0000000), 0.6f to Color(0xC4000000), 1f to Color.Transparent))
            .padding(start = 28.dp, end = 28.dp, top = 8.dp, bottom = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val drivers by Drivers.list.collectAsStateWithLifecycle()
        val driver by Drivers.active.collectAsStateWithLifecycle()
        if (drivers.size > 1) Box(Modifier.tap("Driver: ${driver.name}. Change driver") { Drivers.asking.value = true }) { Avatar(driver, 40) }
        T(clock, 18, weight = FontWeight.SemiBold)
        DueBadge(s)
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
                T(w.location.substringBefore(","), 15, C.dim, modifier = Modifier.widthIn(max = 152.dp), maxLines = 1)
            }
        }
        Spacer(Modifier.weight(1f))
        if (s.statusIcons) {
            val (online, phone) = status
            StatusItem(Ic.bluetooth, phone ?: "No phone", phone != null) { onOpen(Screen.CONNECT) }
            StatusItem(Ic.pin, if (gpsOn) "GPS $sats sats" else "GPS off", gpsOn && sats > 0) { onOpen(Screen.MAP) }
        }
        StatusItem(Ic.wifi, if (status.first) "Online" else "Offline", status.first) { onOpen(Screen.CONNECT) }
        BatteryStatus()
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

/** Speed, limit and gas in one card. */
@Composable
private fun DriveCard(s: AppSettings, modifier: Modifier, onSetLimit: () -> Unit) {
    val fix by DriveState.fix.collectAsStateWithLifecycle()
    val limit by DriveState.speedLimitMph.collectAsStateWithLifecycle()
    val road by DriveState.roadName.collectAsStateWithLifecycle()
    val over by DriveState.overLimit.collectAsStateWithLifecycle()
    val stale = gpsStale()
    val f = fix
    val shown = smoothMph(f?.mph ?: 0f)
    val speedColor by animateColorAsState(if (over) C.red else C.text, tween(300), label = "speed")
    val edge by animateColorAsState(if (over) C.red.copy(alpha = 0.7f) else Color.Transparent, tween(300), label = "edge")

    Column(
        modifier.card().border(2.dp, edge, RoundedCornerShape(28.dp)).clickable { MapUi.peek.value++ }.padding(horizontal = 24.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (f == null || stale) "--" else Fmt.speed(shown, s),
                    color = speedColor,
                    fontSize = 84.sp, lineHeight = 84.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-3).sp,
                    style = BaseText,
                )
                T(if (f == null) "Waiting for GPS" else if (stale) "GPS signal slow" else Fmt.speedUnit(s), 15, C.dim, FontWeight.Medium)
            }
            if (s.showSign) LimitSign(limit, over, s, onSetLimit)
        }
        road?.let { T(it, 15, C.dim, FontWeight.Medium, maxLines = 1) }
        if (s.showRange || s.showMpg || s.showOdo) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x1FFFFFFF)))
            if (s.showRange || s.showMpg) GasLine(s)
            if (s.showOdo) OdoLine(s)
        }
    }
}

/** Total miles on the car: the dash reading you typed in, plus what's been driven since. */
@Composable
private fun OdoLine(s: AppSettings) {
    val total by TripsRepo.liveMiles.collectAsStateWithLifecycle()
    val miles = VehicleMath.odometer(s, total)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Glyph(Ic.odo, 20.dp, C.dim)
        if (miles == null) T("Set odometer in Settings", 14, C.dim, FontWeight.Medium)
        else {
            T(Fmt.dist(miles, s, 0), 18, C.text, FontWeight.SemiBold, Modifier.weight(1f))
            T("odometer", 14, C.dim, FontWeight.Medium)
        }
    }
}

/** Gas at a glance. Changing it is in Settings > Vehicle. */
@Composable
internal fun GasLine(s: AppSettings) {
    val total by TripsRepo.liveMiles.collectAsStateWithLifecycle()
    val known = s.fillTotal >= 0f
    val range = VehicleMath.rangeMiles(s, total)
    val low = known && s.lowFuelAlert && range < 40
    val part = if (s.tankGal > 0f) (VehicleMath.gallonsLeft(s, total) / s.tankGal).toFloat().coerceIn(0f, 1f) else 0f

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Glyph(Ic.fuel, 20.dp, if (low) C.amber else C.dim)
        if (s.showRange && !known) T("Gas not set", 14, C.dim, FontWeight.Medium, Modifier.weight(1f))
        else if (s.showRange) {
            T(if (known) Fmt.dist(range, s, 0) else "--", 18, if (low) C.amber else C.text, FontWeight.SemiBold)
            if (known) T("%.1f gal".format(VehicleMath.gallonsLeft(s, total)), 14, C.dim, FontWeight.Medium)
            Box(Modifier.weight(1f).height(5.dp).clip(CircleShape).background(Color(0x24FFFFFF))) {
                if (known) Box(Modifier.fillMaxWidth(part).fillMaxHeight().clip(CircleShape).background(if (low) C.amber else LocalAccent.current))
            }
        } else Spacer(Modifier.weight(1f))
        if (s.showMpg) T("%.0f mpg".format(s.mpg), 14, C.dim, FontWeight.Medium)
    }
}

/** True when the GPS has gone quiet, so an old speed isn't left on screen as if it were current. */
@Composable
internal fun gpsStale(): Boolean {
    val fix by DriveState.fix.collectAsStateWithLifecycle()
    val stale by produceState(false, fix) {
        val f = fix ?: return@produceState
        value = false
        delay((f.time + 4_000 - System.currentTimeMillis()).coerceAtLeast(0))
        value = true
    }
    return stale
}

/** Counts to the new speed quickly. Short, so the number is never noticeably behind. */
@Composable
private fun smoothMph(mph: Float): Float = animateFloatAsState(mph, tween(350, easing = LinearEasing), label = "mph").value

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
private fun MapButtons(clean: Boolean, modifier: Modifier, onSearch: () -> Unit) {
    val muted by DriveState.alertsMuted.collectAsStateWithLifecycle()
    val follow by MapUi.follow.collectAsStateWithLifecycle()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        IconBtn(Ic.search, "Search destination", glass = true) { onSearch() }
        val eye = Prefs.settings.collectAsStateWithLifecycle().value.driverView
        IconBtn(Ic.car, if (eye) "Show the map" else "Driver's view", glass = true, tint = if (eye) LocalAccent.current else C.text) {
            MapUi.follow.value = true
            Prefs.update { it.copy(driverView = !eye) }
        }
        AnimatedVisibility(!clean || !follow) {
            IconBtn(Ic.target, "Recenter on car", glass = true, tint = if (follow) LocalAccent.current else C.text) { MapUi.follow.value = true }
        }
        AnimatedVisibility(!clean) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(Triple(Ic.plus, "Zoom in", 0.5f), Triple(Ic.minus, "Zoom out", -0.5f)).forEach { (icon, label, step) ->
                    IconBtn(icon, label, glass = true) {
                        MapUi.peek.value++
                        MapUi.follow.value = true
                        Prefs.update { it.copy(mapZoom = (it.mapZoom + step).coerceIn(-4f, 2f)) }
                    }
                }
                IconBtn(
                    if (muted) Ic.muted else Ic.sound,
                    if (muted) "Unmute speed alerts" else "Mute speed alerts",
                    tint = if (muted) C.red else C.text, glass = true,
                ) { MapUi.peek.value++; DriveState.alertsMuted.value = !muted }
            }
        }
    }
}

/** Speed and the limit sign, top right while following a route. */
@Composable
private fun SpeedCluster(s: AppSettings, modifier: Modifier, onSetLimit: () -> Unit) {
    val fix by DriveState.fix.collectAsStateWithLifecycle()
    val shown = smoothMph(DriveState.fix.collectAsStateWithLifecycle().value?.mph ?: 0f)
    val stale = gpsStale()
    val limit by DriveState.speedLimitMph.collectAsStateWithLifecycle()
    val over by DriveState.overLimit.collectAsStateWithLifecycle()
    Row(
        modifier.card().background(if (over) Color(0xCC531A16) else Color(0xB30B0D10)).blockTouches()
            .padding(start = 22.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            T(fix?.takeIf { !stale }?.let { Fmt.speed(shown, s) } ?: "--", 50, if (over) C.red else C.text, FontWeight.Bold)
            T(Fmt.speedUnit(s), 14, C.dim, FontWeight.Medium)
        }
        if (s.showSign) LimitSign(limit, over, s, onSetLimit)
    }
}

@Composable
private fun Dock(current: Screen, modifier: Modifier, onPick: (Screen) -> Unit) {
    val context = LocalContext.current
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    var vol by remember { mutableStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC)) }
    // Follow changes made with the unit's own knob or by switching driver
    LaunchedEffect(Unit) { while (true) { delay(1000); vol = audio.getStreamVolume(AudioManager.STREAM_MUSIC) } }
    fun step(dir: Int) {
        try { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0) } catch (_: SecurityException) {}
        vol = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
    }
    Row(
        modifier.fillMaxWidth()
            .background(Brush.verticalGradient(0f to Color.Transparent, 0.32f to Color(0xD9000000), 1f to Color(0xFA000000)))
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
        VolumePill(vol, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1), ::step) { level ->
            try { audio.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0) } catch (_: SecurityException) {}
            vol = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        }
    }
}

@Composable
private fun VolumeKey(sign: String, onClick: () -> Unit) {
    Box(
        Modifier.size(60.dp).clip(RoundedCornerShape(30.dp)).background(Color(0x1FFFFFFF)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { T(sign, 34, C.text) }
}

/** Big round buttons either side of a bar you can tap or slide. */
@Composable
private fun VolumePill(vol: Int, max: Int, step: (Int) -> Unit, set: (Int) -> Unit) {
    val accent = LocalAccent.current
    val change by rememberUpdatedState(set)
    Row(
        Modifier.height(68.dp).clip(RoundedCornerShape(34.dp)).background(Color(0xFF1B1E23))
            .border(1.dp, Color(0x24FFFFFF), RoundedCornerShape(34.dp)).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VolumeKey("−") { step(AudioManager.ADJUST_LOWER) }
        Column(
            Modifier.width(170.dp).fillMaxHeight()
                .pointerInput(max) { detectTapGestures { change((it.x / size.width * max).roundToInt().coerceIn(0, max)) } }
                .pointerInput(max) {
                    detectHorizontalDragGestures { p, _ -> change((p.position.x / size.width * max).roundToInt().coerceIn(0, max)) }
                },
            verticalArrangement = Arrangement.Center,
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                T("Volume", 13, C.dim)
                T("${vol * 100 / max}%", 15, C.text, FontWeight.SemiBold)
            }
            Box(Modifier.padding(top = 7.dp).fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(Color(0x2EFFFFFF))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth((vol.toFloat() / max).coerceIn(0f, 1f)).background(accent))
            }
        }
        VolumeKey("+") { step(AudioManager.ADJUST_RAISE) }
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
