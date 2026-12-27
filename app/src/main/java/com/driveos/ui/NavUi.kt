package com.driveos.ui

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

/** Big directions down the left side: this turn, the one after, then arrival. */
@Composable
fun NavGuide(n: NavState, s: AppSettings, modifier: Modifier) {
    val steps = n.route?.steps
    val step = steps?.getOrNull(n.stepIndex)
    val soon = step != null && !n.arrived && n.toNextM < 150
    val accent = LocalAccent.current
    // The card turns blue when it's time to turn
    val fill by animateColorAsState(if (soon) lerp(accent, Color.Black, 0.35f) else Color.Transparent, tween(350), label = "soon")
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.fillMaxWidth().card().background(fill).blockTouches()) {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (step == null) {
                    T(n.error ?: "Finding the best route", 28, weight = FontWeight.SemiBold)
                    T(n.dest.name, 20, C.dim, maxLines = 2)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        Box(
                            Modifier.size(112.dp).clip(RoundedCornerShape(30.dp)).background(if (soon) Color.White else accent),
                            contentAlignment = Alignment.Center,
                        ) { Glyph(turnIcon(if (n.arrived) Turn.ARRIVE else step.turn), 76.dp, C.onAccent) }
                        T(if (n.arrived) "Here" else NavRepo.distanceText(n.toNextM, s), 52, weight = FontWeight.SemiBold, maxLines = 1)
                    }
                    T(if (n.arrived) "You've arrived at ${n.dest.name}" else step.text, 28, weight = FontWeight.SemiBold, maxLines = 2)
                }
            }
            val then = steps?.getOrNull(n.stepIndex + 1)
            if (then != null && !n.arrived) Row(
                Modifier.fillMaxWidth().background(Color(0x40000000)).padding(horizontal = 22.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                T("Then", 17, C.dim)
                Glyph(turnIcon(then.turn), 26.dp)
                T(then.text, 17, modifier = Modifier.weight(1f), maxLines = 1)
            }
        }
        Row(
            Modifier.fillMaxWidth().card().blockTouches().padding(start = 22.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                if (n.route != null) {
                    val eta = DateFormat.format(if (s.clock24) "H:mm" else "h:mm a", Date(System.currentTimeMillis() + (n.remainSec * 1000).toLong()))
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        T(minutes(n.remainSec), 28, C.green, FontWeight.SemiBold, maxLines = 1)
                        T("$eta", 20, modifier = Modifier.padding(bottom = 2.dp), maxLines = 1)
                    }
                    T(NavRepo.distanceText(n.remainM, s) + when {
                        n.route.live && n.route.delaySec >= 60 -> " · ${n.route.delaySec / 60} min of traffic"
                        n.route.live -> " · live traffic"
                        else -> " · no live traffic"
                    }, 15, C.dim, maxLines = 1)
                }
            }
            Btn("End", Modifier.width(92.dp), Color(0xFFB3322F), height = 60.dp) { NavRepo.stop() }
        }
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
