package com.driveos.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.data.DriveState
import com.driveos.data.Prefs
import com.driveos.service.NavRepo
import com.driveos.service.OfflineAreas
import com.driveos.service.Place

@Composable
internal fun OfflineMapSettings() {
    val areas by OfflineAreas.saved.collectAsStateWithLifecycle()
    val progress by OfflineAreas.progress.collectAsStateWithLifecycle()
    val message by OfflineAreas.message.collectAsStateWithLifecycle()
    val fix by DriveState.fix.collectAsStateWithLifecycle()
    val recent = remember { NavRepo.recents().take(4) }
    var center by remember { mutableStateOf<Place?>(null) }
    var km by remember { mutableIntStateOf(1) }
    var confirm by remember { mutableStateOf("") }
    var open by remember { mutableStateOf(false) }
    SettingRow("Offline maps", "${areas.size} saved · Roads, places and basic car directions") {
        Btn(if (open) "Close" else "Manage", Modifier.width(140.dp)) { open = !open }
    }
    val settings by Prefs.settings.collectAsStateWithLifecycle()
    if (!open || (carMoving() && !settings.driveTesting)) return
    val here = fix?.let { Place("%.3f, %.3f".format(it.lat,it.lon),"GPS",it.lat,it.lon) }
    val target = center ?: here
    if (progress.isEmpty()) {
        SettingRow("Center", target?.name ?: "Waiting for GPS") {
            Btn("Current GPS", Modifier.width(146.dp)) { center = null }
        }
        recent.forEach { p ->
            SettingRow(p.name, p.detail.take(60)) {
                Btn("Use place", Modifier.width(146.dp)) { center = p }
            }
        }
        SettingRow("Area width", "Square centered here · Use Wi-Fi. Dense areas may need a smaller download.") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (size in listOf(1,2,5)) Btn("${size*2} km", Modifier.width(94.dp),
                    if (km == size) LocalAccent.current else C.button, if (km == size) C.onAccent else C.text) { km = size }
            }
        }
        SettingRow("Save area", "OpenStreetMap via Overpass and OpenFreeMap · Up to about 110 MB. Routes must stay inside one area. Follow posted signs.") {
            if (target != null) Btn("Download", Modifier.width(146.dp)) { OfflineAreas.download(target, km) }
        }
    } else SettingRow(progress) {
        Btn("Cancel", Modifier.width(146.dp)) { OfflineAreas.cancel() }
    }
    if (message.isNotEmpty()) T(message, 16, LocalAccent.current)
    areas.forEach { area ->
        SettingRow(area.name, "${area.box.km*2} km wide · %.1f MB · Saved offline".format(area.bytes/1048576.0)) {
            Btn(if (confirm == area.id) "Confirm delete" else "Remove", Modifier.width(176.dp)) {
                if (confirm == area.id) OfflineAreas.remove(area) else confirm = area.id
            }
        }
    }
}
