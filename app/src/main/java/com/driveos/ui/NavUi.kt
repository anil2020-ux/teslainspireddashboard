package com.driveos.ui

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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.data.AppSettings
import com.driveos.data.DriveState
import com.driveos.data.MapUi
import com.driveos.data.Prefs
import com.driveos.service.NavRepo
import com.driveos.service.NavState
import com.driveos.service.Place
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

/** Next turn, over the map. */
@Composable
fun NavCard(n: NavState, s: AppSettings, modifier: Modifier) {
    Row(
        modifier.card().blockTouches().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val step = n.route?.steps?.getOrNull(n.stepIndex)
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(LocalAccent.current), contentAlignment = Alignment.Center) {
            Glyph(turnIcon(if (n.arrived) Turn.ARRIVE else step?.turn ?: Turn.STRAIGHT), 38.dp, C.onAccent)
        }
        Column(Modifier.weight(1f)) {
            if (step == null) {
                T(n.error ?: "Finding the best route", 18, weight = FontWeight.SemiBold)
                T(n.dest.name, 15, C.dim, maxLines = 1)
            } else if (n.arrived) {
                T("You've arrived", 24, weight = FontWeight.SemiBold)
                T(n.dest.name, 15, C.dim, maxLines = 1)
            } else {
                T(NavRepo.distanceText(n.toNextM, s), 28, weight = FontWeight.SemiBold)
                T(step.text, 16, maxLines = 2)
                val eta = DateFormat.format(if (s.clock24) "H:mm" else "h:mm a", Date(System.currentTimeMillis() + (n.remainSec * 1000).toLong()))
                val traffic = when {
                    n.route.live && n.route.delaySec >= 60 -> " · ${n.route.delaySec / 60} min traffic"
                    n.route.live -> " · live traffic"
                    else -> ""
                }
                T("${minutes(n.remainSec)} · ${NavRepo.distanceText(n.remainM, s)} · arrive $eta$traffic", 14, C.dim, maxLines = 1)
            }
        }
        Btn("End") { NavRepo.stop() }
    }
}

@Composable
fun NavPanel(s: AppSettings, onStarted: () -> Unit) {
    val nav by NavRepo.nav.collectAsStateWithLifecycle()
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    fun go(p: Place) { NavRepo.start(p); MapUi.follow.value = true; onStarted() }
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

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!typing) T("Where to?", 22, weight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Input(q, "Address, store or city", Modifier.weight(1f)) { q = it }
            if (typing) IconBtn(Ic.close, "Clear", size = 50.dp, background = C.button, corner = 16.dp) { q = "" }
        }
        note?.let { T(it, 15, C.dim) }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val list = results
            if (list == null) {
                val recent = NavRepo.recents()
                if (recent.isNotEmpty()) item { T("Recent", 13, C.dim) }
                items(recent) { PlaceRow(it, s) { go(it) } }
            } else items(list) { PlaceRow(it, s) { go(it) } }
        }
        // Give the keyboard and suggestions the whole panel while typing
        if (typing) return@Column
        Row(verticalAlignment = Alignment.CenterVertically) {
            T("Voice directions", 15, modifier = Modifier.weight(1f))
            Toggle(s.voiceNav, "Voice directions") { on -> Prefs.update { it.copy(voiceNav = on) } }
        }
        if (nav != null) Btn("End route", Modifier.fillMaxWidth()) { NavRepo.stop() }
        T("Or hold a spot on the map to drive there. Search by Photon, routes by ${if (s.tomtomKey.isBlank()) "OSRM on the FOSSGIS server" else "TomTom"}.", 11, C.dim)
    }
}

@Composable
private fun PlaceRow(p: Place, s: AppSettings, onClick: () -> Unit) {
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
    }
}
