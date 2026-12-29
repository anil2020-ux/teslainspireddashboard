package com.driveos.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.data.*
import com.driveos.service.DriveMoments
import com.driveos.service.NavRepo
import com.driveos.service.RouteWeather
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapView
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.*
import java.util.Date

@Composable
internal fun MomentsOverlay() {
    val bye by DriveMoments.goodbye.collectAsStateWithLifecycle()
    val departure by DriveMoments.departure.collectAsStateWithLifecycle()
    val nav by NavRepo.nav.collectAsStateWithLifecycle()
    val n = nav
    val farewell = bye
    if (farewell != null) {
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0xFF172B41),C.dock)))
            .blockTouches(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                T("DRIVEOS   /   TODAY", 16, LocalAccent.current, FontWeight.SemiBold)
                T(farewell.greeting, 46, weight = FontWeight.Bold, maxLines = 1)
                T("You drove ${farewell.distance} today", 28)
                T(farewell.wish, 23, C.dim)
            }
        }
    } else if (departure != null && n != null && n.dest == departure && !n.arrived) {
        val weather by RouteWeather.ahead.collectAsStateWithLifecycle()
        val context = LocalContext.current
        val lines = remember(n.route, weather) { DriveMoments.briefing(context,n,weather) }
        Box(Modifier.fillMaxSize().padding(top = 76.dp), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.width(390.dp).card().background(C.dock).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                T("Before you go", 23, LocalAccent.current, FontWeight.SemiBold)
                lines.forEach { T(it, 17) }
                Btn("Dismiss", Modifier.fillMaxWidth()) { DriveMoments.departure.value = null }
            }
        }
    }
}

@Composable
internal fun TripReplay(t: Trip, s: AppSettings, close: () -> Unit) {
    BackHandler { close() }
    val scope = rememberCoroutineScope()
    var replay by remember(t.id) { mutableStateOf<Replay?>(null) }
    LaunchedEffect(t.id) { replay = withContext(Dispatchers.IO) { DriveJournal.load(t.id) } }
    var confirm by remember { mutableStateOf(false) }
    val data = replay
    val date = android.text.format.DateFormat.format("MMM d, yyyy · HH:mm",Date(t.start)).toString()
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(26.dp)) {
        Column(Modifier.width(334.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Btn("Back to trips",Modifier.fillMaxWidth(),height = 54.dp,onClick = close)
            T(date,20,C.dim)
            T(Fmt.dist(t.miles,s),36,LocalAccent.current,FontWeight.Bold)
            T("${hm(t.elapsedSec)}  ·  %.2f gal estimated".format(t.gallons),18)
            if (data != null) {
                if (data.points.isNotEmpty()) T("${data.points.count { it.stopped }} stops of at least one minute",16,C.dim)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (label in listOf("Work","Personal")) {
                        val selected = data.tag == label
                        Btn(label, Modifier.weight(1f),if (selected) LocalAccent.current else C.button,
                            if (selected) C.onAccent else C.text,54.dp) {
                            val value = if (selected) "" else label
                            replay = data.copy(tag=value)
                            scope.launch(Dispatchers.IO) { DriveJournal.label(t.id,value) }
                        }
                    }
                }
                if (data.points.isNotEmpty()) Btn(if (confirm) "Confirm erase trail" else "Erase GPS trail",Modifier.fillMaxWidth()) {
                    if (!confirm) confirm = true else scope.launch {
                        withContext(Dispatchers.IO) { DriveJournal.erase(t.id) }
                        replay = data.copy(points=emptyList())
                    }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(24.dp)).background(C.tile),
            contentAlignment = Alignment.Center) {
            when {
                data == null -> T("Loading drive…")
                data.points.size < 2 -> T("No recorded trail for this drive",20,C.dim)
                else -> ReplayMap(data.points)
            }
        }
    }
}

@Composable
private fun ReplayMap(points: List<TracePoint>) {
    val context = LocalContext.current
    val view = remember { MapView(context).apply { onCreate(null) } }
    val path = remember(points) { points.map { Point.fromLngLat(it.lon,it.lat) } }
    var cursor by remember { mutableStateOf<GeoJsonSource?>(null) }
    var playing by remember { mutableStateOf(true) }
    var frame by remember { mutableIntStateOf(0) }
    DisposableEffect(view) {
        var disposed = false
        view.onStart()
        view.onResume()
        view.getMapAsync { map ->
            if (!disposed) map.setStyle("asset://map_graphite.json") { style ->
                if (!disposed) {
                    style.addSource(GeoJsonSource("trail", LineString.fromLngLats(path)))
                    style.addLayer(LineLayer("trail-line","trail").withProperties(lineColor(0xFF62B9FF.toInt()),lineWidth(5f),lineJoin("round")))
                    val stops = points.indices.filter { points[it].stopped }.map { Feature.fromGeometry(path[it]) }
                    style.addSource(GeoJsonSource("pauses",FeatureCollection.fromFeatures(stops)))
                    style.addLayer(CircleLayer("pause-dots","pauses").withProperties(circleColor(0xFFFFBD58.toInt()),circleRadius(6f)))
                    val dot = GeoJsonSource("cursor",path.first())
                    style.addSource(dot)
                    style.addLayer(CircleLayer("moving-dot","cursor").withProperties(circleColor(0xFFFFFFFF.toInt()),
                        circleRadius(8f),circleStrokeWidth(3f),circleStrokeColor(0xFF2168CE.toInt())))
                    view.post {
                        if (!disposed) {
                            val bounds = LatLngBounds.Builder().includes(points.map { LatLng(it.lat,it.lon) }).build()
                            map.moveCamera(CameraUpdateFactory.newLatLngBounds(bounds,64))
                            cursor = dot
                        }
                    }
                }
            }
        }
        onDispose {
            disposed = true
            view.onPause()
            view.onStop()
            view.onDestroy()
        }
    }
    LaunchedEffect(cursor,playing) {
        val dot = cursor ?: return@LaunchedEffect
        if (playing) {
            if (frame == 300) frame = 0
            while (frame < 300) {
                val index = frame * path.lastIndex / 300.0
                val a = path[index.toInt()]
                val b = path[(index.toInt()+1).coerceAtMost(path.lastIndex)]
                val f = index % 1
                dot.setGeoJson(Point.fromLngLat(a.longitude()*(1-f)+b.longitude()*f, a.latitude()*(1-f)+b.latitude()*f))
                delay(40)
                frame++
            }
            dot.setGeoJson(path.last())
            playing = false
        }
    }
    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
        Btn(if (playing) "Pause" else if (frame == 300) "Replay" else "Resume",
            Modifier.align(Alignment.BottomCenter).padding(bottom=16.dp).width(160.dp)) { playing = !playing }
    }
}
