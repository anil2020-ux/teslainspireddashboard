package com.driveos.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.driveos.service.BtDevice
import com.driveos.service.PhoneGps

/** Asked once: the tablet's own GPS, or a paired phone's. */
@Composable
fun GpsChoice(devices: List<BtDevice>, onDone: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Color(0xF60C1016)).blockTouches().padding(40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        T("Which GPS should the car use?", 34, weight = FontWeight.SemiBold)
        T("For a phone, install DriveOS Phone on it and press Start. Change this any time in Settings, Map.", 16, C.dim)
        Btn("This tablet", Modifier.width(420.dp), height = 60.dp) { PhoneGps.choose(""); onDone() }
        devices.take(3).forEach { d ->
            Btn(d.name, Modifier.width(420.dp), height = 60.dp) { PhoneGps.choose(d.address); onDone() }
        }
    }
}
