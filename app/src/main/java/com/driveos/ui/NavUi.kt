package com.driveos.ui

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.DisposableEffect
import com.driveos.data.VehicleMath
import com.driveos.data.TripsRepo
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import com.driveos.service.Lane
import com.driveos.service.Landmarks
import androidx.compose.foundation.layout.height
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.data.AppSettings
import com.driveos.data.DriveState
import com.driveos.data.MapUi
import com.driveos.data.Prefs
import com.driveos.service.GuidanceSignal
import com.driveos.service.NavRepo
import com.driveos.service.Route
import com.driveos.service.NavState
import com.driveos.service.Preview
import com.driveos.service.Faster
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.itemsIndexed
import com.driveos.service.Place
import com.driveos.service.BitChordBridge
import com.driveos.service.CarFeaturesRepo
import com.driveos.service.MediaRepo
import com.driveos.service.SavedPlaceSlot
import com.driveos.service.Turn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Date
import kotlin.math.roundToInt

private fun turnIcon(t: Turn): ImageVector = when (t) {
    Turn.LEFT -> Ic.turnLeft
    Turn.RIGHT -> Ic.turnRight
    Turn.SLIGHT_LEFT -> Ic.slightLeft
    Turn.SLIGHT_RIGHT -> Ic.slightRight
    Turn.UTURN -> Ic.uturn
    Turn.ROUNDABOUT -> Ic.roundabout
    Turn.ARRIVE -> Ic.pin
    Turn.STRAIGHT -> Ic.straight
}

private fun minutes(sec: Double): String = (sec / 60).roundToInt().coerceAtLeast(1).let { if (it >= 60) "${it / 60} h ${it % 60} min" else "$it min" }

/** Green when the way is clear, yellow with some traffic, red with a lot. White when there is no live traffic. */
private fun trafficColor(r: Route): Color = when {
    !r.live -> C.text
    r.delaySec >= 600 || r.delaySec >= r.seconds * 0.3 -> C.red
    r.delaySec >= 120 -> C.amber
    else -> C.green
}

private val turnCard = Color(0xF50A0A0A)   // same near-black as the other cards

/** The next turn, big, with the one after it. */
@Composable
fun NavGuide(n: NavState, s: AppSettings, modifier: Modifier) {
    val online by GuidanceSignal.online.collectAsStateWithLifecycle()
    val weak by GuidanceSignal.weak.collectAsStateWithLifecycle()
    if (!n.arrived && n.route != null && (weak || n.error != null)) {
        Column(modifier.card().background(turnCard).blockTouches().padding(22.dp)) {
            T(if (weak) "Weak GPS" else "Off route", 28, C.amber, FontWeight.SemiBold)
            T(if (weak) "Guidance paused until position is reliable"
                else if (online) "Reconnecting to your route" else "Checking saved roads · reconnect if unavailable", 19, C.text)
        }
        return
    }
    val steps = n.route?.steps
    val step = steps?.getOrNull(n.stepIndex)
    val soon = step != null && !n.arrived && n.toNextM < 150
    val accent = LocalAccent.current
    val mono = s.nightLook == "Black"   // black and white to match the black map
    val fill by animateColorAsState(if (soon) (if (mono) Color(0xF52E2E2E) else lerp(accent, Color.Black, 0.4f)) else turnCard, tween(350), label = "soon")
    Column(modifier.card().background(fill).blockTouches()) {
        Column(Modifier.padding(horizontal = 22.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if ((!online || n.route?.offline == true) && !n.arrived) T(if (n.route?.offline == true) "Offline route · Check road signs" else "Offline · Saved directions", 16, C.amber, FontWeight.Medium)
            if (step == null) {
                T(n.error ?: "Finding the best route", 28, weight = FontWeight.SemiBold)
                T(n.dest.name, 20, C.text, maxLines = 2)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Glyph(turnIcon(if (n.arrived) Turn.ARRIVE else step.turn), 80.dp, if (soon || mono) Color.White else accent)
                    T(if (n.arrived) "Here" else NavRepo.distanceText(n.toNextM, s), 56, weight = FontWeight.Bold, maxLines = 1)
                }
                AnimatedContent(
                    if (n.arrived) "You've arrived at ${n.dest.name}" else step.text,
                    transitionSpec = { (fadeIn(tween(260, 60)) + slideInVertically(tween(300)) { it / 3 }) togetherWith fadeOut(tween(120)) },
                    label = "step",
                ) { words -> T(words, 28, weight = FontWeight.SemiBold, maxLines = 2) }
                if (!n.arrived) HighwaySign(step)
                val mark by Landmarks.current.collectAsStateWithLifecycle()
                if (!n.arrived) mark?.let { T(it.cue, 22, accent, FontWeight.SemiBold, maxLines = 1) }
                // Which lane to be in, from about a mile before the turn
                // An exit with no lane data still shows the choice: carry on, or take it
                val lanes = step.lanes.takeIf { it.size > 1 } ?: if (!step.leaving) emptyList() else {
                    val off = Lane(listOf(step.turn), step.turn)
                    val on = Lane(listOf(Turn.STRAIGHT), null)
                    if (step.turn == Turn.LEFT || step.turn == Turn.SLIGHT_LEFT) listOf(off, on) else listOf(on, off)
                }
                AnimatedVisibility(!n.arrived && lanes.size > 1 && n.toNextM < 1600) { LaneRow(lanes) }
            }
        }
        val weather by com.driveos.service.RouteWeather.ahead.collectAsStateWithLifecycle()
        if (!n.arrived && n.toNextM > 500) weather?.let { alert ->
            val span = if (alert.duration > 0) " · ~${alert.duration} min stretch" else ""
            T("${alert.kind} in ~${alert.minutes} min$span", 16, C.amber, FontWeight.Medium,
                Modifier.padding(start = 22.dp, bottom = 12.dp), maxLines = 1)
        }
        val then = steps?.getOrNull(n.stepIndex + 1)
        if ((weather == null || n.toNextM <= 500) && then != null && step != null && !n.arrived && step.towns.isBlank() && step.lanes.size < 2 && !step.leaving) Row(
            Modifier.fillMaxWidth().background(Color(0x47000000)).padding(horizontal = 22.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            T("Then", 19, weight = FontWeight.Medium)
            Glyph(turnIcon(then.turn), 30.dp, Color.White)
            // The same words twice in a row read like a mistake, so say how far on it is
            val same = then.text == step.text
            T(if (same) "again in ${NavRepo.distanceText(then.at - step.at, s)}" else then.text, 19, modifier = Modifier.weight(1f), maxLines = 1)
        }
    }
}

/** The lanes left to right. Yours are lit. */
@Composable
private fun LaneRow(lanes: List<Lane>) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        lanes.forEach { lane ->
            Box(
                Modifier.weight(1f).height(54.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (lane.follow != null) Color(0x40FFFFFF) else Color(0x14FFFFFF)),
                contentAlignment = Alignment.Center,
            ) {
                lane.arrows.filter { it != lane.follow }.forEach { Glyph(turnIcon(it), 34.dp, Color(0x59FFFFFF)) }
                lane.follow?.let { Glyph(turnIcon(it), 34.dp, Color.White) }
            }
        }
    }
}

/** Time left, arrival time and distance. */
@Composable
fun ArrivalCard(n: NavState, s: AppSettings, modifier: Modifier) {
    val route = n.route
    Column(
        modifier.card().background(Color(0xD90B0D10)).blockTouches().padding(start = 24.dp, end = 14.dp, top = 14.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            if (n.continuation != null) T("Stop: ${n.dest.name}", 14, C.dim, FontWeight.SemiBold, maxLines = 1)
            if (route == null) T(n.dest.name, 20, weight = FontWeight.SemiBold, maxLines = 1)
            else {
                val eta = DateFormat.format(if (s.clock24) "H:mm" else "h:mm a", Date(System.currentTimeMillis() + (n.remainSec * 1000).toLong()))
                val tint = trafficColor(route)
                T(minutes(n.remainSec), 40, tint, FontWeight.Bold, maxLines = 1)
                T("$eta  \u2022  ${NavRepo.distanceText(n.remainM, s)}", 18, tint, FontWeight.Medium, maxLines = 1)
                T(when {
                    route.live && route.delaySec >= 60 -> "${route.delaySec / 60} min of traffic"
                    route.live -> "Live traffic"
                    else -> "No live traffic"
                }, 14, if (route.live) tint else C.dim, maxLines = 1)
                val gone = route.meters - n.remainM
                route.tolls.firstOrNull { it.endInclusive > gone }?.let {
                    T(if (it.start <= gone) "On a toll road" else "Toll road in ${NavRepo.distanceText(it.start - gone, s)}", 15, C.amber, FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
        if (route != null && !n.arrived && !n.parking) Btn(if (n.continuation == null) "+ Stop" else "Edit stop", Modifier.width(86.dp), height = 60.dp) {
            NavRepo.stopMenu.value = !NavRepo.stopMenu.value
        }
        IconBtn(Ic.close, "End route", size = 60.dp, iconSize = 30.dp, background = Color(0xFFB3322F), corner = 32.dp) { NavRepo.stop() }
      }
      if (s.showRange || s.showMpg) {
          Box(Modifier.fillMaxWidth().padding(end = 10.dp).height(1.dp).background(Color(0x29FFFFFF)))
          Box(Modifier.padding(end = 10.dp)) { GasLine(s) }
      }
      if (s.showOdo) TripOdometer(s)
    }
}

/** The car's total miles under the arrival time, big enough to read at a glance. */
@Composable
private fun TripOdometer(s: AppSettings) {
    val summary by TripsRepo.summary.collectAsStateWithLifecycle()
    val miles = VehicleMath.odometer(s, summary.totalMiles)
    Box(Modifier.fillMaxWidth().padding(end = 10.dp).height(1.dp).background(Color(0x29FFFFFF)))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Glyph(Ic.odo, 24.dp, C.dim)
        if (miles == null) T("Set odometer in Settings", 15, C.dim, FontWeight.Medium)
        else {
            T(Fmt.dist(miles, s, 0), 26, C.text, FontWeight.SemiBold, Modifier.weight(1f))
            T("ODOMETER", 12, C.dim, FontWeight.Bold, Modifier.padding(end = 10.dp))
        }
    }
}

/** The ways there, before setting off. The map behind shows them all. */
@Composable
fun RouteChooser(p: Preview, s: AppSettings, modifier: Modifier) {
    Column(
        modifier.card().background(Color(0xF20B0D10)).blockTouches().padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        T(p.dest.name, 22, weight = FontWeight.SemiBold, maxLines = 1)
        if (p.dest.detail.isNotBlank()) T(p.dest.detail, 16, C.dim, maxLines = 3)
        if (p.options.isEmpty()) T(p.error ?: "Finding routes", 15, C.dim)
        val quickest = p.options.minOfOrNull { it.seconds } ?: 0.0
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(p.options) { i, r ->
                val on = i == p.selected
                val eta = DateFormat.format(if (s.clock24) "H:mm" else "h:mm a", Date(System.currentTimeMillis() + (r.seconds * 1000).toLong()))
                val extra = ((r.seconds - quickest) / 60).roundToInt()
                Column(
                    Modifier.fillMaxWidth().tap("Route ${i + 1}, ${minutes(r.seconds)}") { NavRepo.choose(i) }
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (on) LocalAccent.current.copy(alpha = 0.28f) else C.tile)
                        .border(2.dp, if (on) LocalAccent.current else Color.Transparent, RoundedCornerShape(18.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        T(minutes(r.seconds), 26, trafficColor(r), FontWeight.Bold)
                        T(if (extra <= 0) "Fastest" else "+$extra min", 13, C.dim, modifier = Modifier.weight(1f))
                        if (r.toll) T("TOLL ROAD", 13, C.amber, FontWeight.Bold)
                    }
                    T("${NavRepo.distanceText(r.meters, s)}  \u2022  arrive $eta", 15, trafficColor(r))
                    val traffic = if (r.offline) "Offline estimate · Check signs" else if (!r.live) "No live traffic" else if (r.delaySec >= 60) "${r.delaySec / 60} min of traffic" else "Light traffic"
                    T(listOfNotNull(r.via?.let { "Via $it" }, traffic).joinToString(" \u00b7 "), 13, C.dim, maxLines = 1)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Btn("Cancel", Modifier.weight(1f), height = 58.dp) { NavRepo.cancel() }
            Btn("Start", Modifier.weight(2f), if (p.options.isEmpty()) C.button else LocalAccent.current, if (p.options.isEmpty()) C.dim else C.onAccent, 58.dp) {
                NavRepo.go(); MapUi.follow.value = true
            }
        }
    }
}

@Composable
fun FasterCard(f: Faster, modifier: Modifier) {
    Column(
        modifier.card().background(Color(0xF20B0D10)).blockTouches().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        T("${(f.savesSec / 60).roundToInt()} min faster route" + if (f.route.toll) " (toll road)" else "", 18, weight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Btn("Keep mine", Modifier.weight(1f), height = 52.dp) { NavRepo.keepRoute() }
            Btn("Switch", Modifier.weight(1f), LocalAccent.current, C.onAccent, 52.dp) { NavRepo.switchToFaster() }
        }
    }
}

@Composable
fun NavPanel(s: AppSettings, onStarted: () -> Unit, onMusic: () -> Unit = {}) {
    val context = LocalContext.current
    val nav by NavRepo.nav.collectAsStateWithLifecycle()
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf<SavedPlaceSlot?>(null) }
    var voiceNote by remember { mutableStateOf<String?>(null) }
    var cleared by remember { mutableIntStateOf(0) }
    val picking by NavRepo.pickingStop.collectAsStateWithLifecycle()
    val stopping = picking && nav?.route != null && nav?.arrived == false
    DisposableEffect(Unit) { onDispose { NavRepo.pickingStop.value = false } }
    val scope = rememberCoroutineScope()
    fun drive(p: Place) {
        val current = nav
        if (stopping && current != null) scope.launch {
            voiceNote = "Adding the stop\u2026"
            if (NavRepo.addStop(current, p, false)) { MapUi.follow.value = true; onStarted() }
            else voiceNote = "Couldn't add that stop. Try again."
        } else { NavRepo.start(p); MapUi.follow.value = true; onStarted() }
    }
    // A tapped result is either somewhere to go, or the place being saved as Home, Work or Favorite
    fun go(p: Place) {
        val slot = saving
        if (slot == null) drive(p) else { CarFeaturesRepo.save(context, slot, p); saving = null; q = "" }
    }
    // Suggestions while typing, a moment after the last letter
    LaunchedEffect(q) {
        val text = q.trim()
        if (text.length < 2) { results = null; note = null; return@LaunchedEffect }
        delay(280)
        val r = withContext(Dispatchers.IO) { runCatching { NavRepo.search(text) } }
        ensureActive()   // a newer letter wins
        if (r.isSuccess) results = r.getOrNull()
        note = when { r.isFailure -> "Search needs internet. Check Wi-Fi and try again."; results.isNullOrEmpty() -> "Nothing found yet"; else -> null }
    }
    val typing = q.isNotEmpty()
    val moving = carMoving()
    var more by remember { mutableStateOf(false) }
    LaunchedEffect(moving) { if (moving) saving = null }
    LaunchedEffect(typing) { if (typing) more = false }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!typing) T(if (stopping) "Add a stop" else "Where to?", 22, weight = FontWeight.SemiBold)
        voiceNote?.let { T(it, 14, C.dim) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (moving) T("Search by voice", 18, modifier = Modifier.weight(1f))
            else Input(q, "Address, store or city", Modifier.weight(1f)) { q = it }
            CarVoiceSearch(
                onNavigation = { said ->
                    val saved = SavedPlaceSlot.entries.firstOrNull { slotName(it).equals(said, true) }?.let { CarFeaturesRepo.get(context, it) }
                    if (saved != null) drive(saved) else q = said
                },
                onMusic = { song ->
                    if (!BitChordBridge.isInstalled(context)) voiceNote = "Install BitChord to play music by voice"
                    else {
                        MediaRepo.switchSource(context.applicationContext, "BitChord")
                        CarFeaturesRepo.voiceMusic.value = song
                        onMusic()
                    }
                },
                onNote = { voiceNote = it },
            )
            if (typing) IconBtn(Ic.close, "Clear", size = 50.dp, background = C.button, corner = 16.dp) { q = "" }
        }
        // One row of shortcuts. Everything else waits behind More.
        if (!typing) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!more && !moving && saving == null) listOf(SavedPlaceSlot.entries[0], SavedPlaceSlot.entries[1]).forEach { slot ->
                val place = CarFeaturesRepo.get(context, slot)
                Btn(
                    slotName(slot), Modifier.weight(1f),
                    background = if (place == null) C.button else LocalAccent.current.copy(alpha = 0.3f),
                ) { if (place != null) drive(place) else saving = slot }
            }
            Btn(if (more) "Back to recent" else "More", Modifier.weight(1f)) { more = !more }
        }
        saving?.let { slot ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                T("Search, then tap the place to save as ${slotName(slot)}", 14, LocalAccent.current, modifier = Modifier.weight(1f))
                Btn("Cancel", height = 40.dp) { saving = null }
            }
        }
        note?.let { T(it, 15, C.dim) }
        if (more && !typing) Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!moving) CarSavedPlaces(saving, { saving = it; if (it != null) more = false }) { drive(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Gas" to "gas station", "Food" to "restaurant", "Coffee" to "coffee", "Parking" to "parking").forEach { (label, words) ->
                    Btn(label, Modifier.weight(1f), height = 50.dp) { q = words }
                }
            }
            Section("Trip options") {
                SettingRow("Voice directions") {
                    Toggle(s.voiceNav, "Voice directions") { on -> Prefs.update { it.copy(voiceNav = on) } }
                }
                if (s.voiceNav) SettingRow("Warnings only, no turns") {
                    Toggle(s.alertsOnly, "Warnings only, no turns") { on -> Prefs.update { it.copy(alertsOnly = on) } }
                }
                SettingRow("Landmarks at turns") {
                    Toggle(s.landmarks, "Landmarks at turns") { on -> Prefs.update { it.copy(landmarks = on) } }
                }
                SettingRow("Trip facts on long drives") {
                    Toggle(s.tripFacts, "Trip facts on long drives") { on -> Prefs.update { it.copy(tripFacts = on) } }
                }
                SettingRow("Calm drive home") {
                    Toggle(s.calmHome, "Calm drive home") { on -> Prefs.update { it.copy(calmHome = on) } }
                }
            }
            T("Or hold a spot on the map to drive there.", 12, C.dim)
        } else
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val list = results
            if (list == null) {
                val recent = if (cleared >= 0) NavRepo.recents() else emptyList()
                if (recent.isNotEmpty()) item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        T("Recent", 13, C.dim, modifier = Modifier.weight(1f))
                        Box(Modifier.height(40.dp).tap("Clear search history") { NavRepo.clearRecents(); cleared++ }, contentAlignment = Alignment.Center) {
                            T("Clear history", 14, LocalAccent.current, FontWeight.SemiBold)
                        }
                    }
                }
                items(if (moving) recent.take(3) else recent) { p -> PlaceRow(p, s, onRemove = { NavRepo.forget(p); cleared++ }) { go(p) } }
            } else items(if (moving) list.take(3) else list) { PlaceRow(it, s) { go(it) } }
        }
        if (!typing && nav != null) Btn("End route", Modifier.fillMaxWidth()) { NavRepo.stop() }
    }
}

@Composable
private fun PlaceRow(p: Place, s: AppSettings, onRemove: (() -> Unit)? = null, onClick: () -> Unit) {
    val f = DriveState.fix.value
    Row(
        Modifier.fillMaxWidth().tap("Drive to ${p.name}", onClick = onClick).clip(RoundedCornerShape(18.dp)).background(C.tile).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Glyph(Ic.pin, 22.dp, LocalAccent.current)
        Column(Modifier.weight(1f)) {
            T(p.name, 16, weight = FontWeight.Medium, maxLines = 1)
            if (p.detail.isNotBlank()) T(p.detail, 13, C.dim, maxLines = 1)
        }
        if (f != null) {
            val d = remember(p) { FloatArray(1).also { android.location.Location.distanceBetween(f.lat, f.lon, p.lat, p.lon, it) }[0].toDouble() }
            T(NavRepo.distanceText(d, s), 13, C.dim)
        }
        if (onRemove != null) Box(Modifier.size(40.dp).tap("Remove ${p.name} from history", onClick = onRemove), contentAlignment = Alignment.Center) {
            Glyph(Ic.close, 18.dp, C.dim)
        }
    }
}
