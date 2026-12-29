package com.driveos.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.driveos.data.DriveState
import com.driveos.data.MapUi
import com.driveos.service.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.geojson.Point

internal fun selectAddress(map: MapLibreMap, at: LatLng, longPress: Boolean): Boolean {
    if ((DriveState.fix.value?.speedMps ?: 0f) > 1f || NavRepo.preview.value != null) return false
    val pixel = map.projection.toScreenLocation(at)
    val hits = map.queryRenderedFeatures(pixel, "brand-logos", "poi-name", "poi-dot")
    val business = hits.firstOrNull { it.geometry() is Point && it.hasProperty("name") && !it.getStringProperty("name").isNullOrBlank() }
    val point = business?.geometry() as? Point
    if (point == null && !longPress && map.cameraPosition.zoom < 15) return false
    MapAddress.selected.value = MapPin(business?.getStringProperty("name").orEmpty(),
        point?.latitude() ?: at.latitude, point?.longitude() ?: at.longitude)
    return true
}

@Composable
internal fun MapAddressCard(pin: MapPin, modifier: Modifier) = key(pin) {
    var address by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pin) {
        address = withContext(Dispatchers.IO) { MapAddress.lookup(pin) }
    }
    BackHandler { MapAddress.selected.value = null }
    val title = pin.name.ifBlank { "Pinned location" }
    Column(modifier.card().background(C.dock).blockTouches().padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        T(title, 23, weight = FontWeight.SemiBold, maxLines = 2)
        T(address ?: "Looking up address…",18, C.text, maxLines = 4)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Btn("Close", Modifier.weight(1f),height = 54.dp) { MapAddress.selected.value = null }
            Btn("Directions",Modifier.weight(1.5f),LocalAccent.current,C.onAccent,54.dp) {
                MapAddress.selected.value = null
                NavRepo.start(Place(title,address ?: pin.coordinates,pin.lat,pin.lon))
                MapUi.follow.value = true
            }
        }
    }
}
