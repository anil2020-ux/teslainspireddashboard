package com.driveos.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.driveos.data.AppSettings
import com.driveos.data.Prefs
import com.driveos.data.TripsRepo
import com.driveos.data.VehicleMath

private data class FuelInput(val text: String, val adding: Boolean = false, val exact: Float? = null)

@Composable
internal fun FuelEditor(s: AppSettings, close: () -> Unit) {
    val tank = s.tankGal
    val start = remember {
        if (s.fillTotal < 0f) 0f else VehicleMath.gallonsLeft(s, TripsRepo.totalMiles).toFloat()
    }
    fun reading(value: Float): FuelInput {
        val bounded = value.coerceIn(0f, tank)
        return FuelInput("%.2f".format(java.util.Locale.US, bounded), exact = bounded)
    }
    val initial = remember { reading(start) }
    var input by remember { mutableStateOf(initial) }
    var undo by remember { mutableStateOf<FuelInput?>(null) }
    fun edit(next: FuelInput) {
        if (next != input) {
            undo = input
            input = next
        }
    }
    val amount = input.exact ?: input.text.replace(',', '.').toFloatOrNull()
    val gallons = ((if (input.adding) start else 0f) + (amount ?: 0f)).coerceIn(0f, tank)
    val gap = Arrangement.spacedBy(10.dp)
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(12.dp).widthIn(max = 600.dp).fillMaxWidth()
                .background(C.panel, RoundedCornerShape(24.dp)).padding(18.dp),
            verticalArrangement = gap,
        ) {
            T("%.2f gal left  ·  %.0f miles left".format(gallons, gallons * s.mpg), 23)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = gap) {
                Row(horizontalArrangement = gap) {
                    listOf("Gallons left", "I added gas").forEachIndexed { index, label ->
                        val adding = index == 1
                        val active = adding == input.adding
                        Btn(label, Modifier.weight(1f), if (active) LocalAccent.current else C.button,
                            if (active) C.onAccent else C.text, 56.dp) {
                            if (!active) edit(if (adding) FuelInput("", true) else reading(gallons))
                        }
                    }
                }
                T(if (input.adding) "Gallons added to %.2f gal".format(start) else "Gallons left (max $tank)", 15, C.dim)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = gap) {
                    fun step(delta: Float) {
                        edit(reading((amount ?: 0f).coerceAtMost(tank) + delta).copy(adding = input.adding))
                    }
                    Btn("− 0.5", Modifier.weight(1f), height = 60.dp) { step(-0.5f) }
                    BasicTextField(
                        value = input.text,
                        onValueChange = { value ->
                            if (value.matches(Regex("[0-9]{0,3}([.,][0-9]{0,3})?"))) {
                                val n = value.replace(',', '.').toFloatOrNull()
                                edit(input.copy(exact = null, text = if (n != null && n > tank) tank.toString() else value))
                            }
                        },
                        modifier = Modifier.weight(1.4f).background(C.button, RoundedCornerShape(14.dp)).padding(14.dp),
                        textStyle = TextStyle(color = C.text, fontSize = 24.sp, textAlign = TextAlign.Center),
                        cursorBrush = SolidColor(LocalAccent.current),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                    )
                    Btn("+ 0.5", Modifier.weight(1f), height = 60.dp) { step(0.5f) }
                }
                if (!input.adding) Row(horizontalArrangement = gap) {
                    listOf("Empty", "¼", "½", "¾", "Full").forEachIndexed { i, label ->
                        Btn(label, Modifier.weight(1f), height = 56.dp) { edit(reading(tank * i / 4)) }
                    }
                }
                Btn("I filled it up", Modifier.fillMaxWidth(), height = 56.dp) { edit(reading(tank)) }
            }
            Row(horizontalArrangement = gap) {
                if (undo != null || s.previousFillTotal >= 0f) {
                    Btn("Undo", Modifier.weight(1f), height = 56.dp) {
                        input = undo ?: reading(VehicleMath.gallonsLeft(
                            s.copy(fillTotal = s.previousFillTotal, fuelGal = s.previousFuelGal),
                            TripsRepo.totalMiles,
                        ).toFloat())
                        undo = null
                    }
                }
                Btn("Cancel", Modifier.weight(1f), height = 56.dp, onClick = close)
                if (amount != null) Btn("Save", Modifier.weight(1f), LocalAccent.current, C.onAccent, 56.dp) {
                    TripsRepo.flushTotal()
                    Prefs.update { VehicleMath.recordFuel(it, TripsRepo.totalMiles, gallons) }
                    close()
                }
            }
        }
    }
}
