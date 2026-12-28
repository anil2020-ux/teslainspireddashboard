package com.driveos.ui

import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** The tablet's battery, drawn the way a car shows it: a filled cell and the percent. */
@Composable
fun BatteryStatus() {
    val context = LocalContext.current
    val state by produceState<Pair<Int, Boolean>?>(null) {
        while (true) {
            val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val plugged = (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
            value = if (level >= 0 && scale > 0) (level * 100 / scale) to plugged else null
            delay(5000)
        }
    }
    val (percent, charging) = state ?: return
    val fill = when {
        charging -> C.green
        percent <= 10 -> C.red
        percent <= 20 -> C.amber
        else -> C.text
    }
    Row(
        Modifier.height(44.dp).semantics { contentDescription = "Battery $percent percent" + if (charging) ", charging" else "" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        T("$percent%", 15, if (!charging && percent <= 20) fill else C.text, FontWeight.SemiBold, maxLines = 1)
        Canvas(Modifier.size(32.dp, 16.dp)) {
            val cap = 3.dp.toPx()
            val line = 1.5.dp.toPx()
            val w = size.width - cap
            drawRoundRect(Color(0x80FFFFFF), Offset(line / 2, line / 2), Size(w - line, size.height - line), CornerRadius(4.dp.toPx()), style = Stroke(line))
            drawRoundRect(Color(0x80FFFFFF), Offset(w + line / 2, size.height * 0.3f), Size(cap - line, size.height * 0.4f), CornerRadius(1.dp.toPx()))
            val pad = line * 2
            drawRoundRect(fill, Offset(pad, pad), Size((w - pad * 2) * percent / 100f, size.height - pad * 2), CornerRadius(2.dp.toPx()))
            if (charging) {
                val cx = w / 2
                val h = size.height
                val bolt = Path().apply {
                    moveTo(cx + h * .12f, h * .08f); lineTo(cx - h * .3f, h * .56f); lineTo(cx, h * .56f)
                    lineTo(cx - h * .12f, h * .92f); lineTo(cx + h * .3f, h * .44f); lineTo(cx, h * .44f); close()
                }
                drawPath(bolt, Color.Black, style = Stroke(line * 1.6f))
                drawPath(bolt, Color.White)
            }
        }
    }
}
