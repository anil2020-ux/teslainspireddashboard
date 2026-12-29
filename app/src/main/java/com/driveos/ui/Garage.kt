package com.driveos.ui

import android.app.DatePickerDialog
import android.content.Context
import android.content.SharedPreferences
import android.location.Location
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.data.*
import com.driveos.service.CarFeaturesRepo
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

// Independent of the dashboard's temporary "peek" mode.
@Composable
internal fun carMoving(): Boolean {
    val fix by DriveState.fix.collectAsStateWithLifecycle()
    return (fix?.speedMps ?: 0f) > 1f
}

private enum class Service(val title: String) {
    OIL("Oil change"), TIRES("Tire rotation"), REGISTRATION("Registration"), INSURANCE("Insurance")
}

private data class Deadline(val miles: Int?, val date: LocalDate?) {
    fun due(odo: Double?, today: LocalDate) =
        (miles != null && odo != null && odo >= miles) || (date != null && date <= today)
}

private fun Context.garage() = getSharedPreferences("garage", Context.MODE_PRIVATE)

@Composable
private fun deadlines(): Map<Service, Deadline> {
    val prefs = LocalContext.current.garage()
    fun read() = Service.entries.associateWith {
        Deadline(prefs.getInt(it.name, 0).takeIf { n -> n > 0 },
            prefs.getString(it.name + "_date", null)?.let(LocalDate::parse))
    }
    var values by remember { mutableStateOf(read()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> values = read() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return values
}

@Composable
internal fun DueBadge(s: AppSettings) {
    val summary by TripsRepo.summary.collectAsStateWithLifecycle()
    val today by produceState(LocalDate.now()) {
        while (true) { value = LocalDate.now(); delay(30_000) }
    }
    val odo = VehicleMath.odometer(s, summary.totalMiles)
    val due = deadlines().filterValues { it.due(odo, today) }.keys
    if (due.isNotEmpty()) {
        val more = if (due.size > 1) " +${due.size - 1}" else ""
        T("${due.first().title} due$more", 15, C.amber, FontWeight.SemiBold)
    }
}

internal fun Context.gasPrice() = garage().getFloat("price", 0f)

@Composable
internal fun GarageSettings(odo: Double?) {
    val context = LocalContext.current
    val prefs = context.garage()
    var price by remember { mutableFloatStateOf(context.gasPrice()) }
    var picking by remember { mutableStateOf<Service?>(null) }
    val values = deadlines()
    Section("Trip estimates") {
        Field("Gas price (USD per gallon)", price.takeIf { it > 0 }?.toString().orEmpty(),
            Modifier.padding(vertical = 14.dp), numeric = true) { raw ->
            val n = raw.replace(',', '.').toFloatOrNull()
            if (n == null || !n.isFinite() || n <= 0) context.toast("Enter a positive gas price")
            else { price = n; prefs.edit().putFloat("price", n).apply() }
        }
    }
    Section("Maintenance") {
        SettingRow("Reminders", if (odo == null) "Set your odometer above for mileage reminders" else "Set miles, a date, or both") {}
        values.forEach { (service, deadline) ->
            val due = deadline.due(odo, LocalDate.now())
            val name = service.name
            SettingRow(service.title, if (due) "Due now" else null) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    key(name, deadline.miles) {
                        Field("Due at (miles)", deadline.miles?.toString().orEmpty(), Modifier.width(210.dp), numeric = true) {
                            val miles = it.toIntOrNull()
                            if (miles == null || miles <= 0) context.toast("Enter a positive mileage")
                            else prefs.edit().putInt(name, miles).apply()
                        }
                    }
                    Btn(deadline.date?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) ?: "Set date",
                        Modifier.width(150.dp), height = 60.dp) { picking = service }
                    Btn(if (due) "Done" else "Clear", Modifier.width(92.dp), height = 60.dp) {
                        prefs.edit().remove(name).remove(name + "_date").apply()
                    }
                }
            }
        }
    }
    picking?.let { service ->
        DisposableEffect(service) {
            val date = values.getValue(service).date ?: LocalDate.now()
            val picker = DatePickerDialog(context, android.R.style.Theme_Material_Dialog_Alert,
                { _, y, m, d ->
                    prefs.edit().putString(service.name + "_date", LocalDate.of(y, m + 1, d).toString()).apply()
                }, date.year, date.monthValue - 1, date.dayOfMonth)
            picker.setOnDismissListener { picking = null }
            picker.show()
            onDispose { picker.dismiss() }
        }
    }
}

@Composable
internal fun ParkingDistance(s: AppSettings) {
    val spot by CarFeaturesRepo.parked.collectAsStateWithLifecycle()
    val fix by DriveState.fix.collectAsStateWithLifecycle()
    val place = spot ?: return
    val here = fix
    val distance = if (here == null) "Waiting for GPS" else {
        val result = FloatArray(1)
        Location.distanceBetween(here.lat, here.lon, place.lat, place.lon, result)
        val meters = result[0].toDouble()
        when {
            meters < here.accuracy.coerceAtLeast(5f) -> "Here"
            meters >= 300 -> Fmt.dist(meters / 1609.344, s, 2)
            s.metric -> "%.0f m".format(meters)
            else -> "%.0f ft".format(meters * 3.28084)
        }
    }
    T("Parked car  ·  $distance", 16, LocalAccent.current, FontWeight.Medium)
}
