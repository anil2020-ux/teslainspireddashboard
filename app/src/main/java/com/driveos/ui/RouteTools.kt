package com.driveos.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.data.AppSettings
import com.driveos.data.DriveState
import com.driveos.service.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun HighwaySign(step: NavStep) {
    if (step.exit.isBlank() && step.shield.isBlank() && step.towns.isBlank()) return
    // The green board is for town names. A lone exit or road number is just its own small badge.
    val board = if (step.towns.isBlank()) Modifier else Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
        .background(Color(0xFF105042)).padding(horizontal = 12.dp, vertical = 8.dp)
    Column(board, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val here by DriveState.stateCode.collectAsStateWithLifecycle()
        val road = roadNumber(step.shield, here)
        if (step.exit.isNotBlank() || step.shield.isNotBlank()) Row(
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (step.exit.isNotBlank()) T("EXIT ${step.exit}", 18, Color.White, FontWeight.Bold,
                Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xFF105042)).border(2.dp, Color.White, RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp), maxLines = 1)
            if (road != null) {
                RoadShield(road, 58.dp)
                if (road.heading.isNotEmpty()) T(road.heading, 18, Color.White, FontWeight.Bold)
            } else if (step.shield.isNotBlank()) T(step.shield, 18, C.dock, FontWeight.Bold,
                Modifier.clip(RoundedCornerShape(8.dp, 8.dp, 16.dp, 16.dp)).background(Color.White)
                    .padding(horizontal = 12.dp, vertical = 4.dp), maxLines = 1)
        }
        if (step.towns.isNotBlank()) T(step.towns, 20, Color.White, FontWeight.SemiBold, maxLines = 2)
    }
}

@Composable
internal fun RouteTools(n: NavState?, s: AppSettings, modifier: Modifier, onSearch: () -> Unit) {
    val school by SpeedLimitRepo.schoolZone.collectAsStateWithLifecycle()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val fact by Narrator.showing.collectAsStateWithLifecycle()
        fact?.let { f ->
            Column(Modifier.fillMaxWidth().card().background(C.panel).blockTouches().padding(horizontal = 18.dp, vertical = 10.dp)) {
                T(f.title, 19, LocalAccent.current, FontWeight.SemiBold, maxLines = 1)
                T(f.where.replaceFirstChar { it.uppercase() }, 14, C.dim, maxLines = 1)
                T(f.words, 14, C.text, maxLines = 4)
                T(if (f.ai) "Told by AI from Wikipedia" else "From Wikipedia", 10, C.dim)
            }
        }
        if (school && s.schoolCard) Notice("School zone", "Watch for children")
        val closure = n?.closureM
        if (closure != null && s.incidentSigns) {
            Notice("Road closed in " + NavRepo.distanceText(closure, s), n.closureNote)
        } else if (s.jamCard) n?.jam?.let { jam ->
            val label = if (jam.routeTotal) "Total route delay" else "Delay"
            Notice("Jam in " + NavRepo.distanceText(jam.meters, s), if (jam.delaySec > 0) "$label  ·  ${jam.delay}" else jam.delay)
        }
        if (n?.route != null && !n.arrived) key(n.dest) {
            if (!n.parking) Stops(n, s, onSearch)
        }
    }
}

@Composable
private fun Notice(title: String, detail: String) {
    Column(Modifier.fillMaxWidth().card().background(C.panel).blockTouches().padding(horizontal = 18.dp, vertical = 10.dp)) {
        T(title, 19, C.amber, FontWeight.SemiBold)
        T(detail, 15, C.text)
    }
}

@Composable
private fun Stops(n: NavState, s: AppSettings, onSearch: () -> Unit) {
    val scope = rememberCoroutineScope()
    val choosing by NavRepo.stopMenu.collectAsStateWithLifecycle()
    var kind by remember { mutableStateOf<StopKind?>(null) }
    var dismissed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val close = n.continuation == null && n.remainM <= 1000
    val category = kind ?: if (!choosing && close && !dismissed) StopKind.PARKING else null
    val parking = category == StopKind.PARKING
    var choices by remember(category) { mutableStateOf<List<StopChoice>?>(null) }
    LaunchedEffect(category) {
        error = false
        if (category == null) return@LaunchedEffect
        val fix = DriveState.fix.value ?: return@LaunchedEffect
        choices = withContext(Dispatchers.IO) { runCatching { RoutePlaces.find(n, fix, category) }.getOrNull() }
        error = choices == null
    }
    fun reset() { kind = null; NavRepo.stopMenu.value = false; dismissed = true; error = false }
    val options = choices
    if (!busy && !choosing && (category == null || (parking && options.isNullOrEmpty()))) return
    Column(Modifier.fillMaxWidth().card().background(C.panel).blockTouches().padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            busy -> T("Preparing route…", 17, modifier = Modifier.padding(12.dp))
            category != null -> {
                T(if (parking) "Parking near destination" else "${category.label}  ·  Estimated extra drive",
                    16, weight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp))
                when {
                    error -> T("Can't get a route. Try again.", 15, C.amber)
                    options == null -> T("Checking the route…", 15, C.dim)
                    options.isEmpty() -> T("No nearby stops found", 15, C.dim)
                    else -> options.take(if (n.jam != null) 2 else 3).forEach { choice ->
                        Column(Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp))
                            .background(C.button).tap("Route to ${choice.place.name}") {
                                if (!busy) {
                                    busy = true
                                    scope.launch {
                                        error = !NavRepo.addStop(n, choice.place, parking)
                                        busy = false
                                    }
                                }
                            }.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            T(choice.place.name, 17, weight = FontWeight.SemiBold, maxLines = 1)
                            val distance = NavRepo.distanceText(choice.meters, s)
                            val detail = if (parking) "$distance to destination" else "+${choice.extraMinutes} min  ·  $distance away"
                            T(detail, 15, LocalAccent.current, maxLines = 1)
                            if (choice.place.detail.isNotBlank()) T(choice.place.detail, 13, C.dim, maxLines = 1)
                        }
                    }
                }
                Btn("Dismiss", Modifier.fillMaxWidth(), height = 52.dp) { reset() }
            }
            else -> {
                val editing = n.continuation != null
                T(if (editing) "Edit stop" else "Add stop", 17, weight = FontWeight.SemiBold, modifier = Modifier.padding(8.dp))
                if (editing) Btn("Remove stop", Modifier.fillMaxWidth(), height = 56.dp) { NavRepo.skipStop() }
                Btn("Address or place", Modifier.fillMaxWidth(), LocalAccent.current, C.onAccent, 58.dp) {
                    NavRepo.pickingStop.value = true; NavRepo.stopMenu.value = false; onSearch()
                }
                listOf(StopKind.GAS, StopKind.FOOD, StopKind.COFFEE).forEach {
                    Btn(it.label, Modifier.fillMaxWidth(), height = 52.dp) { kind = it }
                }
                Btn("Cancel", Modifier.fillMaxWidth(), height = 48.dp) { reset() }
            }
        }
    }
}
