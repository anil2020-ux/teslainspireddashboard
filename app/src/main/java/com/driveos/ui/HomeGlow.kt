package com.driveos.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.service.GoingHome
import com.driveos.service.HomeDrive
import kotlinx.coroutines.delay

/** The warm light on the way home. It only paints, so every touch still goes to what's underneath. */
@Composable
internal fun HomeGlow() {
    val home by HomeDrive.state.collectAsStateWithLifecycle()
    var last by remember { mutableStateOf<GoingHome?>(null) }
    home?.let { last = it }
    val h = last ?: return
    val warm by animateFloatAsState(if (home != null && h.night) 1f else 0f, tween(3_000), label = "warm")
    if (warm > 0f) Box(Modifier.fillMaxSize().background(Color(0xFFFF8A30).copy(alpha = 0.09f * warm)))

    var hello by remember { mutableStateOf(false) }
    LaunchedEffect(home != null, h.arrived) {
        hello = home != null
        if (!h.arrived) { delay(9_000); hello = false }
    }
    val words by animateFloatAsState(if (hello && home != null) 1f else 0f, tween(1_800), label = "hello")
    if (words <= 0f) return
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = (if (h.arrived) 0.72f else 0f) * words)), Alignment.Center) {
        Column(
            Modifier.graphicsLayer { alpha = words }.card().background(Color(0xD9100C09)).padding(horizontal = 48.dp, vertical = 26.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            T(h.title, 38, Color(0xFFFFE2C2), FontWeight.SemiBold, maxLines = 1)
            T(h.detail, 20, Color(0xFFD9B898), maxLines = 1)
        }
    }
}
