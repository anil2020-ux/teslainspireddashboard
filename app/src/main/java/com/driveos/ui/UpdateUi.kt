package com.driveos.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.BuildConfig
import com.driveos.service.UpdateStep
import com.driveos.service.Updater
import com.driveos.service.Version

@Composable
fun FeatureList(versions: List<Version>) {
    versions.forEach { v ->
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (versions.size > 1) T("Version ${v.name}", 14, C.dim, FontWeight.Medium)
            v.features.forEach { f ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.offset(y = 8.dp).size(7.dp).clip(CircleShape).background(LocalAccent.current))
                    T(f, 17, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/** "There's a new version", with everything added since the installed one. */
@Composable
fun UpdateDialog() {
    val context = LocalContext.current
    val news by Updater.news.collectAsStateWithLifecycle()
    val step by Updater.step.collectAsStateWithLifecycle()
    val newest = news.firstOrNull() ?: return
    Box(Modifier.fillMaxSize().background(Color(0xB3000000)).blockTouches(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(640.dp).card().background(Color(0xFF14181D)).padding(30.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Column {
                T("DriveOS ${newest.name} is ready", 28, weight = FontWeight.SemiBold)
                T("You have ${BuildConfig.VERSION_NAME}. Here's what's new:", 16, C.dim)
            }
            Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) { FeatureList(news) }
            when (val st = step) {
                is UpdateStep.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    T("Downloading ${st.percent}%", 16)
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(Color(0x24FFFFFF))) {
                        Box(Modifier.fillMaxWidth(st.percent / 100f).fillMaxHeight().clip(CircleShape).background(LocalAccent.current))
                    }
                }
                is UpdateStep.NeedsPermission -> T("Android needs your OK once: turn on Allow from this source, then come back.", 16, C.amber)
                is UpdateStep.Failed -> T(st.why, 16, C.amber)
                is UpdateStep.Offer -> T("Your settings, drivers and trips stay. Android asks you to confirm the install.", 14, C.dim)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Btn("Later", Modifier.weight(1f), height = 58.dp) { Updater.later() }
                if (step !is UpdateStep.Downloading) Btn(
                    when (step) { is UpdateStep.NeedsPermission -> "Allow"; is UpdateStep.Failed -> "Try again"; else -> "Update now" },
                    Modifier.weight(1f), LocalAccent.current, C.onAccent, 58.dp,
                ) { if (step is UpdateStep.NeedsPermission) context.open(Updater.permissionIntent(context)) else Updater.update(context) }
            }
        }
    }
}
