package com.driveos.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.data.DriveState
import com.driveos.data.Driver
import com.driveos.data.Drivers
import kotlinx.coroutines.delay

@Composable
fun Avatar(d: Driver, size: Int) {
    val c = Color(d.color)
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(Brush.verticalGradient(listOf(c, lerp(c, Color.Black, 0.45f)))),
        contentAlignment = Alignment.Center,
    ) { T(d.name.take(1).uppercase(), (size * 0.44f).toInt(), Color.White, FontWeight.SemiBold) }
}

/** Shown when the car starts. Keeps the last driver after 20 s, or as soon as the car moves. */
@Composable
fun DriverPicker() {
    val context = LocalContext.current
    val list by Drivers.list.collectAsStateWithLifecycle()
    val active by Drivers.active.collectAsStateWithLifecycle()
    var left by remember { mutableIntStateOf(20) }
    LaunchedEffect(Unit) {
        while (left > 0 && (DriveState.fix.value?.mph ?: 0f) < 5f) { delay(1000); left-- }
        Drivers.asking.value = false
    }
    Column(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFA0C1016), Color(0xF2131A24)))).blockTouches().padding(40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(48.dp, Alignment.CenterVertically),
    ) {
        T("Who's driving?", 40, weight = FontWeight.SemiBold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(36.dp)) {
            list.forEach { d ->
                Column(
                    Modifier.width(170.dp).tap("Drive as ${d.name}") { Drivers.choose(context, d) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(Modifier.border(3.dp, if (d.id == active.id) Color.White else Color.Transparent, CircleShape).padding(7.dp)) { Avatar(d, 136) }
                    T(d.name, 22, weight = FontWeight.Medium, maxLines = 1)
                    if (d.owner) T("Owner", 14, C.dim)
                }
            }
        }
        T("Continuing as ${active.name} in $left s", 16, C.dim)
    }
}

/** Settings > Drivers */
@Composable
fun DriversTab() {
    val context = LocalContext.current
    val list by Drivers.list.collectAsStateWithLifecycle()
    val active by Drivers.active.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<String?>(null) }
    fun add() {
        when {
            name.isBlank() -> context.toast("Type a name first")
            list.any { it.name.equals(name.trim(), true) } -> context.toast("There's already a ${name.trim()}")
            else -> { val d = Drivers.add(name); name = ""; context.toast("${d.name} added") }
        }
    }

    T("Each driver keeps their own volume, map, speed alerts, display and recent places. Mileage and gas belong to the car.", 14, C.dim)
    Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        list.forEach { d ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(C.tile).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Avatar(d, 48)
                    Column(Modifier.weight(1f)) {
                        T(d.name, 18, weight = FontWeight.Medium, maxLines = 1)
                        T(listOfNotNull(if (d.owner) "Owner" else null, if (d.id == active.id) "Driving now" else null).joinToString(" · ").ifEmpty { "Driver" }, 13, if (d.id == active.id) C.green else C.dim)
                    }
                    if (d.id != active.id) Btn("Switch", height = 44.dp) { Drivers.choose(context, d) }
                    if (active.owner || d.id == active.id) Btn(if (open == d.id) "Close" else "Edit", height = 44.dp) { open = if (open == d.id) null else d.id; removing = null }
                }
                if (open == d.id) {
                    Field("Name", d.name) { v -> if (v.isNotBlank()) Drivers.change(d.copy(name = v.take(20))) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Drivers.colors.forEach { c ->
                            Box(
                                Modifier.size(48.dp).tap("Color") { Drivers.change(d.copy(color = c)) }
                                    .border(2.dp, if (c == d.color) C.text else Color.Transparent, CircleShape).padding(6.dp).clip(CircleShape).background(Color(c)),
                            )
                        }
                        Box(Modifier.weight(1f))
                        if (active.owner && !d.owner) Btn(
                            if (removing == d.id) "Tap again to remove" else "Remove",
                            background = if (removing == d.id) Color(0xFFB3322F) else C.button, height = 44.dp,
                        ) { if (removing == d.id) { Drivers.remove(context, d); removing = null } else removing = d.id }
                    }
                }
            }
        }
        if (active.owner) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Input(name, "New driver's name", Modifier.weight(1f), onDone = { add() }) { name = it.take(20) }
            Btn("Add driver", background = LocalAccent.current, color = C.onAccent, height = 50.dp) { add() }
        } else T("Only the owner can add or remove drivers.", 14, C.dim)
    }
}
