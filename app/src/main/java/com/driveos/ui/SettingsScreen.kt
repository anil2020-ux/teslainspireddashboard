package com.driveos.ui

import com.driveos.service.PhoneGps
import com.driveos.service.Updater
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import com.driveos.service.NavRepo
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.BuildConfig
import com.driveos.data.AppSettings
import com.driveos.data.Prefs
import com.driveos.data.TripsRepo
import com.driveos.data.VehicleMath
import com.driveos.service.CompatItem
import com.driveos.service.PowerScreen
import com.driveos.service.Storyteller
import com.driveos.service.SpeedAlertManager
import com.driveos.service.Support
import com.driveos.service.SystemInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private enum class Tab(val label: String, val about: String) {
    ALERTS("Alerts", "Speed, traffic and road warnings"),
    MAP("Map", "How the map looks and guides you"),
    MARKER("Car marker", "Your car on the map"),
    DISPLAY("Display", "Screen, power and units"),
    VEHICLE("Vehicle", "Gas, odometer and maintenance"),
    DRIVERS("Drivers", "A profile for each person"),
    KEYS("API keys", "Optional services. Keys stay on this tablet."),
    COMPAT("Compatibility", "What this head unit can do"),
    ABOUT("About", "Version, updates and credits");

    val icon get() = when (this) {
        ALERTS -> Ic.sound
        MAP -> Ic.map
        MARKER -> Ic.car
        DISPLAY -> Ic.sun
        VEHICLE -> Ic.fuel
        DRIVERS -> Ic.person
        KEYS -> Ic.key
        COMPAT -> Ic.check
        ABOUT -> Ic.info
    }
}

@Composable
fun SettingsScreen(s: AppSettings, modifier: Modifier, onDone: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(Tab.ALERTS) }
    Row(modifier.card().blockTouches()) {
        Column(
            Modifier.width(232.dp).fillMaxHeight().background(Color(0x33000000)).padding(horizontal = 12.dp, vertical = 14.dp),
        ) {
            T("Settings", 20, weight = FontWeight.Bold, modifier = Modifier.padding(start = 12.dp, bottom = 10.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Tab.entries.forEach { t ->
                    val on = t == tab
                    Row(
                        Modifier
                            .fillMaxWidth().height(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (on) Color(0x1FFFFFFF) else Color.Transparent)
                            .clickable { tab = t }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Glyph(t.icon, 20.dp, if (on) LocalAccent.current else C.dim)
                        T(t.label, 15, if (on) C.text else C.dim, if (on) FontWeight.SemiBold else FontWeight.Medium)
                    }
                }
            }
            Btn("Done", Modifier.fillMaxWidth().padding(top = 8.dp), C.text, C.dock) { onDone() }
        }
        key(tab) {
            Column(
                Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 26.dp, vertical = 18.dp),
            ) {
                T(tab.label, 24, weight = FontWeight.Bold)
                T(tab.about, 13, C.dim)
                when (tab) {
                    Tab.ALERTS -> AlertsTab(s)
                    Tab.MAP -> MapTab(s)
                    Tab.MARKER -> MarkerTab(s)
                    Tab.DISPLAY -> DisplayTab(s)
                    Tab.VEHICLE -> VehicleTab(s)
                    Tab.DRIVERS -> Column(Modifier.padding(top = 18.dp)) { DriversTab() }
                    Tab.KEYS -> KeysTab(s)
                    Tab.COMPAT -> CompatTab()
                    Tab.ABOUT -> AboutTab(s)
                }
            }
        }
    }
}

/**
 * A key is never shown again once saved. It is typed hidden, and afterwards only
 * the fact that one is there, with Replace and Remove.
 */
@Composable
private fun SecretRow(title: String, note: String, value: String, onSave: (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    val save = {
        val typed = text.trim()
        if (typed.isNotEmpty()) onSave(typed)
        text = ""
        editing = false
    }
    SettingRow(title, if (value.isBlank()) note else "Saved and hidden  ••••••••") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!editing) {
                Btn(if (value.isBlank()) "Add key" else "Replace", height = 44.dp) { editing = true; removing = false }
                if (value.isNotBlank()) Btn(
                    if (removing) "Tap again to remove" else "Remove",
                    background = if (removing) Color(0xFFB3322F) else C.button, height = 44.dp,
                ) { if (removing) { onSave(""); removing = false } else removing = true }
            }
        }
    }
    if (editing) Row(
        Modifier.fillMaxWidth().padding(bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Ready to paste straight away
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        Input(text, "Paste your key here", Modifier.weight(1f).focusRequester(focus), password = true, onDone = save) { text = it }
        Btn("Save", background = LocalAccent.current, color = C.onAccent) { save() }
        Btn("Cancel") { text = ""; editing = false }
    }
}

@Composable
private fun KeysTab(s: AppSettings) {
    val tomtom by NavRepo.tomtomStatus.collectAsStateWithLifecycle()
    Section("Live traffic") {
        SecretRow("TomTom", "Free at developer.tomtom.com", s.tomtomKey) { v ->
            Prefs.update { it.copy(tomtomKey = v, traffic = v.isNotBlank()) }
        }
        SettingRow("Arrival times", if (s.tomtomKey.isBlank()) "Without a TomTom key these are estimates with no traffic" else tomtom) {}
    }
    val story by Storyteller.status.collectAsStateWithLifecycle()
    Section("AI trip storyteller") {
        SettingRow("Which AI", "Uses your own key. They may charge for it.") {
            Pills(listOf("Claude" to "Claude", "ChatGPT" to "ChatGPT", "DeepSeek" to "DeepSeek", "Gemini" to "Gemini"), s.aiProvider) { v ->
                Prefs.update { it.copy(aiProvider = v) }
            }
        }
        key(s.aiProvider) {
            SecretRow("${s.aiProvider} key", "No key saved", Storyteller.keyFor(s)) { k ->
                Prefs.update {
                    when (it.aiProvider) {
                        "ChatGPT" -> it.copy(openaiKey = k)
                        "DeepSeek" -> it.copy(deepseekKey = k)
                        "Gemini" -> it.copy(geminiKey = k)
                        else -> it.copy(aiKey = k)
                    }
                }
            }
        }
        SettingRow("Status", story) {}
    }
}

@Composable
private fun NumberSlider(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    // Drag locally, save once on release
    var v by remember(value) { mutableIntStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Slider(
            value = v.toFloat(),
            onValueChange = { v = (it / 5).roundToInt() * 5 },
            onValueChangeFinished = { onChange(v) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = Color.White, activeTrackColor = LocalAccent.current, inactiveTrackColor = Color(0xFF3A434D),
            ),
            modifier = Modifier.width(240.dp).semantics { contentDescription = label },
        )
        T("$v%", 14, modifier = Modifier.width(48.dp))
    }
}

@Composable
private fun Swatches(colors: List<Pair<String, Long>>, selected: Long, onPick: (Long) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        colors.forEach { (name, c) ->
            Box(
                Modifier
                    .size(46.dp)
                    .border(2.dp, if (c == selected) C.text else Color.Transparent, CircleShape)
                    .padding(5.dp)
                    .clip(CircleShape)
                    .background(Color(c))
                    .clickable { onPick(c) }
                    .semantics { contentDescription = name + if (c == selected) ", selected" else "" },
            )
        }
    }
}

@Composable
private fun AlertsTab(s: AppSettings) {
    val context = LocalContext.current
    val tester = remember { SpeedAlertManager(context) }
    DisposableEffect(Unit) { onDispose { tester.release() } }

    Section("Speed limit") {
        SettingRow("Show speed limit sign", "Tap the sign to correct a road's limit") {
            Toggle(s.showSign, "Show speed limit sign") { on -> Prefs.update { it.copy(showSign = on) } }
        }
        SettingRow("Warn me when speeding") {
            Toggle(s.speedWarn, "Speed limit warning") { on -> Prefs.update { it.copy(speedWarn = on) } }
        }
        if (s.speedWarn) {
            SettingRow("Over the limit by (mph)") {
                Pills(listOf("0" to 0, "+3" to 3, "+5" to 5, "+10" to 10), s.tolerance) { v -> Prefs.update { it.copy(tolerance = v) } }
            }
            SettingRow("Sound") {
                Pills(listOf("Ding" to "Ding", "Chime" to "Chime", "Voice" to "Voice"), s.sound) { v -> Prefs.update { it.copy(sound = v) } }
            }
            SettingRow("Repeat") {
                Pills(listOf("Once" to 0, "10 s" to 10, "15 s" to 15, "30 s" to 30), s.repeatSec) { v -> Prefs.update { it.copy(repeatSec = v) } }
            }
        }
    }
    Section("Warning sound") {
        SettingRow("Volume") {
            NumberSlider("Warning volume", s.warnVolume, 0..100) { v -> Prefs.update { it.copy(warnVolume = v) } }
        }
        SettingRow("Lower music during warnings") {
            Toggle(s.duck, "Lower music during warning") { on -> Prefs.update { it.copy(duck = on) } }
        }
        SettingRow("Test the warning") { Btn("Play", height = 44.dp) { tester.test(s) } }
    }
    Section("Traffic and road work") {
        SettingRow("Traffic jam card", "Distance and delay ahead") {
            Toggle(s.jamCard, "Traffic jam card") { on -> Prefs.update { it.copy(jamCard = on) } }
        }
        SettingRow("Spoken traffic warning", "Needs voice directions on") {
            Toggle(s.jamVoice, "Spoken traffic warning") { on -> Prefs.update { it.copy(jamVoice = on) } }
        }
        SettingRow("Road work and closures on the map") {
            Toggle(s.incidentSigns, "Roadwork and closure signs") { on -> Prefs.update { it.copy(incidentSigns = on) } }
        }
        SettingRow("Road work and closure sound", "One ding for a report ahead on your route") {
            Toggle(s.incidentSound, "Roadwork and closure sound") { on -> Prefs.update { it.copy(incidentSound = on) } }
        }
        SettingRow("Drive around closures", "Even if the other way takes longer") {
            Toggle(s.closureDetours, "Automatic closure detours") { on -> Prefs.update { it.copy(closureDetours = on) } }
        }
    }
    Section("School zones") {
        SettingRow("School zone card") {
            Toggle(s.schoolCard, "School zone card") { on -> Prefs.update { it.copy(schoolCard = on) } }
        }
        SettingRow("School zone chime") {
            Toggle(s.schoolChime, "School zone chime") { on -> Prefs.update { it.copy(schoolChime = on) } }
        }
    }
}

private val LOOKS = listOf(
    Triple("Black", Color(0xFF000000), Color(0xFF454545)),
    Triple("Carbon", Color(0xFF1D1F23), Color(0xFF646B76)),
    Triple("Midnight", Color(0xFF1B3554), Color(0xFF6079A6)),
    Triple("Graphite", Color(0xFF2A2D32), Color(0xFF8D95A1)),
    Triple("Ocean", Color(0xFF151B24), Color(0xFF55667B)),
)

/** Little map previews to pick from. */
@Composable
private fun LookPicker(s: AppSettings) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        LOOKS.forEach { (name, bg, road) ->
            val on = s.nightLook == name
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Canvas(
                    Modifier.size(96.dp, 62.dp).tap("$name map") { Prefs.update { it.copy(nightLook = name, mapTheme = if (it.mapTheme == "Day") "Night" else it.mapTheme) } }
                        .clip(RoundedCornerShape(14.dp)).background(bg)
                        .border(2.dp, if (on) LocalAccent.current else Color(0x33FFFFFF), RoundedCornerShape(14.dp)),
                ) {
                    val w = size.width; val h = size.height
                    val soft = road.copy(alpha = 0.45f)
                    drawLine(soft, Offset(0f, h * .3f), Offset(w, h * .12f), 3.dp.toPx())
                    drawLine(soft, Offset(0f, h * .95f), Offset(w, h * .72f), 3.dp.toPx())
                    drawLine(soft, Offset(w * .22f, 0f), Offset(w * .3f, h), 3.dp.toPx())
                    drawLine(road, Offset(w * .62f, 0f), Offset(w * .52f, h), 7.dp.toPx())
                    drawLine(Color(s.accent), Offset(w * .575f, h * .45f), Offset(w * .52f, h), 5.dp.toPx())
                }
                T(name, 13, if (on) C.text else C.dim)
            }
        }
    }
}

@Composable
private fun MapTab(s: AppSettings) {
    LocationSection()
    Section("Look") {
        SettingRow("Night map") { LookPicker(s) }
        SettingRow("Theme", "Auto follows sunset and sunrise") {
            Pills(listOf("Day" to "Day", "Night" to "Night", "Auto" to "Auto"), s.mapTheme) { v -> Prefs.update { it.copy(mapTheme = v) } }
        }
    }
    Section("Camera") {
        SettingRow("Direction") {
            Pills(listOf("Heading up" to true, "North up" to false), s.headingUp) { v -> Prefs.update { it.copy(headingUp = v) } }
        }
        SettingRow("Driver's view", "See the road ahead from your seat") {
            Toggle(s.driverView, "Driver's view") { on -> Prefs.update { it.copy(driverView = on) } }
        }
        SettingRow("Immersive navigation", "Lower 3D view while you follow directions") {
            Toggle(s.immersiveNavigation, "Immersive navigation") { on -> Prefs.update { it.copy(immersiveNavigation = on) } }
        }
        SettingRow("Zoom out with speed", "See farther ahead on the highway") {
            Toggle(s.zoomWithSpeed, "Zoom out with speed") { on -> Prefs.update { it.copy(zoomWithSpeed = on) } }
        }
    }
    Section("Offline maps") { OfflineMapSettings() }
    Section("Routes") {
        SettingRow("Use toll roads", "Off: a toll road is only offered if it saves time") {
            Toggle(s.useTolls, "Use toll roads") { on -> Prefs.update { it.copy(useTolls = on) } }
        }
        SettingRow("Live traffic colors", if (s.tomtomKey.isBlank()) "Add a TomTom key under API keys" else null) {
            Toggle(s.traffic, "Live traffic") { on -> Prefs.update { it.copy(traffic = on) } }
        }
    }
}

@Composable
private fun LocationSection() {
    val context = LocalContext.current
    val chosen by PhoneGps.address.collectAsStateWithLifecycle()
    val live by PhoneGps.live.collectAsStateWithLifecycle()
    val devices = remember { SystemInfo.btDevices(context) }
    Section("Location") {
        SettingRow(
            "GPS from",
            when {
                chosen.isBlank() && devices.isEmpty() -> "Pair your phone over Bluetooth to use its GPS"
                chosen.isBlank() -> "To use your phone, install DriveOS Phone on it and press Start"
                live -> "Using your phone's GPS"
                else -> "Waiting for DriveOS Phone. Using the tablet's GPS meanwhile"
            }
        ) {
            Pills(listOf("Tablet" to "") + devices.sortedByDescending { it.address == chosen }.take(3).map { it.name to it.address }, chosen) { PhoneGps.choose(it) }
        }
    }
}

@Composable
private fun MarkerTab(s: AppSettings) {
    Section("Style") {
        SettingRow("Shape") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Marker(s, Modifier.size(100.dp))
                Pills(listOf("Car" to "Car", "Arrow" to "Arrow", "Dot" to "Dot"), s.markerShape) { v -> Prefs.update { it.copy(markerShape = v) } }
            }
        }
        SettingRow("Color") {
            Swatches(
                listOf("Red" to 0xFFE5484D, "White" to 0xFFEDEEF0, "Silver" to 0xFF8B939C, "Black" to 0xFF2A3038, "Blue" to 0xFF3E8BFF, "Green" to 0xFF2FBF71, "Amber" to 0xFFF5A524),
                s.markerColor,
            ) { v -> Prefs.update { it.copy(markerColor = v) } }
        }
        SettingRow("Size") {
            NumberSlider("Marker size", s.markerSize, 70..150) { v -> Prefs.update { it.copy(markerSize = v) } }
        }
    }
    Section("Position on screen") {
        SettingRow("Left or right", "0% is the middle") {
            NumberSlider("Car left or right", s.carX, -100..100) { v -> Prefs.update { it.copy(carX = v) } }
        }
        SettingRow("Up or down", "Lower shows more road ahead") {
            NumberSlider("Car up or down", s.carY, -100..100) { v -> Prefs.update { it.copy(carY = v) } }
        }
    }
}

@Composable
private fun DisplayTab(s: AppSettings) {
    val context = LocalContext.current
    Section("Screen") {
    SettingRow("Full screen", "Hides the Android status and navigation bars") {
        Toggle(s.fullScreen, "Full screen") { on -> Prefs.update { it.copy(fullScreen = on) } }
    }
    SettingRow("Status icons in top bar", "Phone, GPS and internet. Clock and weather always show.") {
        Toggle(s.statusIcons, "Status icons") { on -> Prefs.update { it.copy(statusIcons = on) } }
        Toggle(s.recordUnplugged, "Record drives while unplugged") { on -> Prefs.update { it.copy(recordUnplugged = on) } }
    }
    SettingRow("Accent color") {
        Swatches(
            listOf("Blue" to 0xFF3E8BFF, "Green" to 0xFF2FBF71, "Amber" to 0xFFF5A524, "Coral" to 0xFFFF7A70),
            s.accent,
        ) { v -> Prefs.update { it.copy(accent = v) } }
    }
    SettingRow("Dim at night", "After sunset, while DriveOS is open") {
        Toggle(s.dimAtNight, "Dim at night") { on -> Prefs.update { it.copy(dimAtNight = on) } }
    }
    SettingRow("Brightness", if (s.brightness == 0) "Follows the device" else "Only while DriveOS is open") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberSlider("Brightness", if (s.brightness == 0) 70 else s.brightness, 5..100) { v -> Prefs.update { it.copy(brightness = v) } }
            if (s.brightness != 0) Btn("Auto", height = 44.dp) { Prefs.update { it.copy(brightness = 0) } }
        }
    }
    }
    Section("Car power") {
    SettingRow("Music follows car power", "Plays when the charger turns on, pauses when it stops.") {
        Toggle(s.musicWithPower, "Music follows car power") { on -> Prefs.update { it.copy(musicWithPower = on) } }
    }
    SettingRow("Screen follows car power", "On when the charger turns on, off when it stops. Allow the Android prompt, and set screen lock to None.") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // Checked again each second, so the button goes once Android says yes
            val missing by produceState(false) {
                while (true) { value = !PowerScreen.canSleep(context) || !PowerScreen.canOpen(context); delay(1000) }
            }
            if (s.screenWithPower && missing) Btn("Finish setup", height = 44.dp) { PowerScreen.askToAllow(context) }
            if (s.screenWithPower && !missing) Btn("Test sleep", height = 44.dp) { PowerScreen.sleep(context) }
            Toggle(s.screenWithPower, "Screen follows car power") { on ->
                Prefs.update { it.copy(screenWithPower = on) }
                if (on) PowerScreen.askToAllow(context)
            }
        }
    }
    SettingRow("Open on startup", "Pick DriveOS as the Home app") {
        Btn("Choose Home app", height = 44.dp) { context.open(Intent(Settings.ACTION_HOME_SETTINGS)) }
    }
    }
    Section("Units") {
        SettingRow("Speed, distance and temperature") {
            Pills(listOf("US" to false, "Metric" to true), s.metric) { v -> Prefs.update { it.copy(metric = v) } }
        }
        SettingRow("Clock") {
            Pills(listOf("12 h" to false, "24 h" to true), s.clock24) { v -> Prefs.update { it.copy(clock24 = v) } }
        }
    }
}

@Composable
private fun VehicleTab(s: AppSettings) {
    val total by TripsRepo.liveMiles.collectAsStateWithLifecycle()
    val context = LocalContext.current
    fun number(v: String, min: Float, max: Float, use: (Float) -> Unit) {
        val n = v.replace(",", "").toFloatOrNull()
        if (n == null || n < min || n > max) context.toast("Enter a number from ${min.toInt()} to ${max.toInt()}") else use(n)
    }
    var editingGas by remember { mutableStateOf(false) }
    if (editingGas) FuelEditor(s) { editingGas = false }
    val known = s.fillTotal >= 0f
    Section("Fuel") {
    SettingRow(
        "Gas in the tank",
        if (known) "%.1f gal left, about %s".format(VehicleMath.gallonsLeft(s, total), Fmt.dist(VehicleMath.rangeMiles(s, total), s, 0))
        else "Not set yet. Set it after your next fill-up",
    ) { Btn("Edit gas", Modifier.width(140.dp), LocalAccent.current, C.onAccent) { editingGas = true } }
    }
    Section("Your car") {
    Column(Modifier.padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Field("Vehicle", s.vehicleName) { v -> Prefs.update { it.copy(vehicleName = v) } }
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Field("Fuel tank (gal)", s.tankGal.toString(), Modifier.weight(1f), numeric = true) { v ->
                number(v, 1f, 100f) { n -> Prefs.update { it.copy(tankGal = n) } }
            }
            Field("Miles per gallon your car gets", s.mpg.toString(), Modifier.weight(1f), numeric = true) { v ->
                number(v, 1f, 200f) { n -> Prefs.update { it.copy(mpg = n) } }
            }
        }
        Field(
            "Odometer (type what your dash shows now, in miles)",
            VehicleMath.odometer(s, total)?.roundToInt()?.toString() ?: "", numeric = true,
        ) { v ->
            number(v, 1f, 999_999f) { n ->
                Prefs.update { it.copy(odometerBase = n, odometerBaseTotal = TripsRepo.totalMiles.toFloat()) }
            }
        }
    }
    }
    GarageSettings(VehicleMath.odometer(s, total))
    Section("Trips and arrivals") {
    SettingRow("Departure briefing", "Show route conditions for ten seconds when parked") {
        Toggle(s.briefing, "Briefing") { on -> Prefs.update { it.copy(briefing = on) } }
    }
    SettingRow("Home farewell", "After a drive, wait ten seconds before screen lock at the last driver's saved Home") {
        Toggle(s.farewell, "Goodbye") { on -> Prefs.update { it.copy(farewell = on) } }
    }
    SettingRow("Trip replay", "Record local GPS trails visible to tablet users. Changes apply to new drives.") {
        Toggle(s.recordReplay, "Record") { on -> Prefs.update { it.copy(recordReplay = on) } }
    }
    }
    Section("On the dashboard") {
    SettingRow("Show miles left on dashboard", "Estimated from fill-ups, tank size and mpg") {
        Toggle(s.showRange, "Show miles left on dashboard") { on -> Prefs.update { it.copy(showRange = on) } }
    }
    SettingRow("Show gas mileage on dashboard", "The mpg you typed above") {
        Toggle(s.showMpg, "Show gas mileage on dashboard") { on -> Prefs.update { it.copy(showMpg = on) } }
    }
    SettingRow("Show odometer on dashboard", "Your dash reading plus miles driven since") {
        Toggle(s.showOdo, "Show odometer on dashboard") { on -> Prefs.update { it.copy(showOdo = on) } }
    }
    SettingRow("Low fuel warning", "Range card turns amber under 40 mi") {
        Toggle(s.lowFuelAlert, "Low fuel warning") { on -> Prefs.update { it.copy(lowFuelAlert = on) } }
    }
    SettingRow("Miles logged by DriveOS") { T(Fmt.dist(total, s), 16, weight = FontWeight.SemiBold) }
    }
}

@Composable
private fun CompatTab() {
    val context = LocalContext.current
    val items by produceState<List<CompatItem>>(emptyList()) {
        while (true) { value = withContext(Dispatchers.IO) { SystemInfo.scan(context) }; delay(5000) }
    }
    Section("Live check") {
        if (items.isEmpty()) SettingRow("Checking…") {}
        items.forEach { i ->
            SettingRow(i.name, i.note) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val fix = i.fix
                    if (i.status == Support.ACCESS && fix != null) Btn("Fix", height = 44.dp) { context.open(Intent(fix)) }
                    Chip(i.status)
                }
            }
        }
    }
}

@Composable
private fun Chip(st: Support) {
    val (bg, fg) = when (st) {
        Support.OK, Support.CONNECTED -> Color(0xFF123322) to Color(0xFF7BE8AD)
        Support.ACCESS, Support.LIMITED -> Color(0xFF3A2C10) to C.amber
        Support.NO -> Color(0xFF3A1716) to Color(0xFFFF9F96)
        Support.UNTESTED -> Color(0xFF252B32) to Color(0xFFC4CBD3)
    }
    T(
        st.label, 13, fg, FontWeight.SemiBold,
        Modifier.clip(RoundedCornerShape(8.dp)).background(bg).padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

@Composable
private fun AboutTab(s: AppSettings) {
    val context = LocalContext.current
    val status by Updater.status.collectAsStateWithLifecycle()
    var older by remember { mutableStateOf(false) }
    var credits by remember { mutableStateOf(false) }
    val history = remember { Updater.history(context) }
    Section("This version") {
        SettingRow("DriveOS ${BuildConfig.VERSION_NAME}", status) {
            Btn("Check for updates", height = 44.dp) { Updater.check(asked = true) }
        }
        SettingRow("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})") {
            Btn("Android settings", height = 44.dp) { context.open(Intent(Settings.ACTION_SETTINGS)) }
        }
    }
    Section("What's new") {
        Column(Modifier.padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            FeatureList(if (older) history else history.take(1))
            if (history.size > 1) Btn(if (older) "Show less" else "Show older versions", height = 44.dp) { older = !older }
        }
    }
    Section("Testing") {
        SettingRow("Use Settings while moving", "For test drives. Let a passenger tap, or pull over first.") {
            Toggle(s.driveTesting, "Use Settings while moving") { on -> Prefs.update { it.copy(driveTesting = on) } }
        }
    }
    Section("Credits") {
        SettingRow("Where the data comes from") { Btn(if (credits) "Hide" else "Show", height = 44.dp) { credits = !credits } }
        if (credits) {
            SettingRow("Map", "OpenFreeMap © OpenMapTiles Data from OpenStreetMap") {}
            SettingRow("Speed limits", "© OpenStreetMap contributors, through Overpass API") {}
            SettingRow("Traffic and TomTom search", "© TomTom, when a TomTom key is set") {}
            SettingRow("Weather", "Open-Meteo.com, CC BY 4.0") {}
            SettingRow("Search and routes", "Photon by Komoot, OSRM on the FOSSGIS server, © OpenStreetMap contributors") {}
        }
    }
}
