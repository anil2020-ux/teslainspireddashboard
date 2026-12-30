package com.driveos.ui

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.background
import kotlin.math.sin
import kotlin.math.cos
import android.graphics.Typeface
import android.graphics.RectF
import android.graphics.Paint
import android.graphics.Bitmap
import androidx.compose.runtime.mutableIntStateOf
import com.driveos.service.SpeedLimitRepo
import com.driveos.service.DayNight
import com.driveos.service.RoadSnap
import com.driveos.service.SmartZoom
import com.driveos.service.ImmersiveView
import org.maplibre.android.style.layers.FillExtrusionLayer
import com.driveos.service.StreetDetail
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.driveos.service.NavRepo
import com.driveos.service.red
import com.driveos.service.RoadIncidents
import com.driveos.service.Route
import com.driveos.service.CarFeaturesRepo
import com.driveos.service.MapAddress
import com.driveos.service.Turn
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.sources.GeoJsonSource
import com.driveos.service.Landmarks
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.material3.Icon
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.driveos.data.AppSettings
import com.driveos.data.DriveState
import com.driveos.data.MapUi
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import java.util.Calendar
import kotlin.math.roundToInt

private const val DAY_STYLE = "asset://map_day.json"     // made by scripts/make_map_styles.py
private fun nightStyle(look: String) = "asset://map_" + when (look) { "Graphite" -> "graphite"; "Ocean" -> "ocean"; "Midnight" -> "midnight"; "Carbon" -> "carbon"; else -> "black" } + ".json"

fun trafficOn(s: AppSettings) = s.traffic && s.tomtomKey.isNotBlank()

/** Full-screen live map with the car on it. [panelOpen] keeps the car clear of the right panel. */
@Composable
fun MapLayer(s: AppSettings, panelOpen: Boolean, navigating: Boolean = false) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val fix by DriveState.fix.collectAsStateWithLifecycle()
    val follow by MapUi.follow.collectAsStateWithLifecycle()

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var styled by remember { mutableIntStateOf(0) }
    val nav by NavRepo.nav.collectAsStateWithLifecycle()
    val preview by NavRepo.preview.collectAsStateWithLifecycle()
    var placed by remember { mutableStateOf(false) }
    var parkedPx by remember { mutableStateOf<Offset?>(null) }
    var peoplePx by remember { mutableStateOf<List<Pair<String, Offset>>>(emptyList()) }
    val lastBearing = remember { floatArrayOf(0f) }
    val lastFixTime = remember { longArrayOf(0L) }

    val mapView = remember {
        MapLibre.getInstance(context)
        // Tie street and label size to the dashboard's scale, so names are readable on any screen
        val options = MapLibreMapOptions.createFromAttributes(context, null)
            .pixelRatio((density.density * 1.3f).coerceAtLeast(1f))
        MapView(context, options).apply { onCreate(null) }
    }

    DisposableEffect(lifecycle, mapView) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            mapView.onDestroy()
        }
    }

    // Where the car is drawn: pulled onto the road it is driving
    val spot = remember { arrayOfNulls<RoadSnap.Spot>(1) }

    fun updateMarker(m: MapLibreMap) {
        val f = DriveState.fix.value ?: return
        val cam = m.cameraPosition
        val following = MapUi.follow.value
        val at = (if (following) cam.target else null) ?: spot[0]?.let { LatLng(it.lat, it.lon) } ?: LatLng(f.lat, f.lon)
        val p = m.projection.toScreenLocation(at)
        MapUi.markerPx.value = Offset(p.x, p.y)
        MapUi.markerRotation.value =
            if (following && (com.driveos.data.Prefs.settings.value.headingUp || NavRepo.nav.value != null)) 0f
            else lastBearing[0] - cam.bearing.toFloat()
        val seen = com.driveos.service.ShareRepo.status.value
        peoplePx = com.driveos.service.ShareRepo.links.value.mapNotNull { link ->
            val s = seen[link.id]?.takeUnless { link.off } ?: return@mapNotNull null
            val lat = s.lat ?: return@mapNotNull null
            val lon = s.lon ?: return@mapNotNull null
            m.projection.toScreenLocation(LatLng(lat, lon)).let { link.name to Offset(it.x, it.y) }
        }
        parkedPx = CarFeaturesRepo.parked.value?.let { spot ->
            val away = FloatArray(1)
            android.location.Location.distanceBetween(f.lat, f.lon, spot.lat, spot.lon, away)
            if (away[0] < 30f) null else m.projection.toScreenLocation(LatLng(spot.lat, spot.lon)).let { Offset(it.x, it.y) }
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.isAttributionEnabled = false   // credit line is drawn by MapCredit
            m.uiSettings.isCompassEnabled = false
            m.cameraPosition = CameraPosition.Builder().target(LatLng(39.5, -98.35)).zoom(3.0).build()
            m.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) MapUi.follow.value = false
            }
            m.addOnMapLongClickListener { p -> selectAddress(m,p,true) }
            m.addOnMapClickListener { p ->
                if (selectAddress(m,p,false)) true else {
                    MapAddress.selected.value = null
                    MapUi.peek.value++
                    false
                }
            }
            m.addOnCameraMoveListener { updateMarker(m) }
            m.addOnCameraIdleListener { updateMarker(m) }
            map = m
        }
    }

    // Day/night, rechecked every minute in Auto
    val autoNight by produceState(DayNight.isNight(), fix != null) { while (true) { value = DayNight.isNight(); delay(60_000) } }
    val night = when (s.mapTheme) { "Day" -> false; "Night" -> true; else -> autoNight }
    val cache = remember(mapView) { com.driveos.service.RouteCache(context) }
    DisposableEffect(cache) { onDispose { cache.clear() } }
    val active = nav?.takeUnless { it.arrived }
    val plan = active?.route ?: preview?.let { it.options.getOrNull(it.selected) }
    val gone = if (plan == null || active == null) 0.0 else (plan.meters - active.remainM).coerceAtLeast(0.0)
    val window = (gone / 10_000).toInt()
    val styleUri = if (night) nightStyle(s.nightLook) else DAY_STYLE
    val connected by com.driveos.service.GuidanceSignal.online.collectAsStateWithLifecycle()
    LaunchedEffect(plan, window, styleUri, connected) {
        if (plan == null) cache.clear()
        else if (connected) {
            kotlinx.coroutines.delay(600)
            cache.prepare(plan, window * 10_000.0, styleUri, density.density)
        }
    }

    val traffic = trafficOn(s)

    LaunchedEffect(map, night, traffic, s.tomtomKey, s.accent, s.nightLook) {
        val m = map ?: return@LaunchedEffect
        fun line(id: String, color: Int, scale: Float, source: String = "route") = LineLayer(id, source).withProperties(
            PropertyFactory.lineColor(color), PropertyFactory.lineCap("round"), PropertyFactory.lineJoin("round"),
            PropertyFactory.lineWidth(Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(12, 5f * scale), Expression.stop(16, 9f * scale), Expression.stop(18, 15f * scale))),
        )
        // On the black map the route is white, like a Tesla
        val mono = night && s.nightLook == "Black"
        m.setStyle(Style.Builder().fromUri(styleUri)) { style ->
            if (traffic) {
                val url = "https://api.tomtom.com/traffic/map/4/tile/flow/relative-delay/{z}/{x}/{y}.png?key=${s.tomtomKey}"
                style.addSource(RasterSource("traffic", TileSet("2.1.0", url), 256))
                val layer = RasterLayer("traffic", "traffic").withProperties(PropertyFactory.rasterOpacity(0.85f))
                val labels = style.layers.firstOrNull { it is SymbolLayer }
                if (labels != null) style.addLayerBelow(layer, labels.id) else style.addLayer(layer)
            }
            style.addSource(GeoJsonSource("selected-place"))
            style.addLayer(CircleLayer("selected-place-dot","selected-place").withProperties(
                PropertyFactory.circleRadius(8f), PropertyFactory.circleColor(0xFF237BEB.toInt()),
                PropertyFactory.circleStrokeColor(0xFFFFFFFF.toInt()), PropertyFactory.circleStrokeWidth(3f)))
            style.addSource(GeoJsonSource("alt"))
            style.addSource(GeoJsonSource("route"))
            style.addImage("route-chevron", routeChevron(density.density, mono))
            style.addSource(GeoJsonSource("jams"))
            style.addSource(GeoJsonSource("dest"))
            style.addSource(GeoJsonSource("turn"))
            style.addSource(GeoJsonSource("signs"))
            style.addSource(GeoJsonSource("landmark"))
            style.addImage("landmark-light", landmarkPin(density.density, s.accent.toInt(), true))
            style.addImage("landmark-place", landmarkPin(density.density, s.accent.toInt(), false))
            style.addSource(GeoJsonSource("incidents"))
            style.addImage(RoadIncidents.WORK, incidentIcon(density.density, false))
            style.addImage(RoadIncidents.CLOSED, incidentIcon(density.density, true))
            style.addImage("stop", stopSign(density.density))
            val badge = (27 * density.density).toInt().coerceAtLeast(27)
            style.addImage("shield-us-interstate", shieldBitmap(ShieldKind.INTERSTATE, "", badge))
            style.addImage("shield-us-highway", shieldBitmap(ShieldKind.US, "", badge))
            style.addImage("shield-us-state", shieldBitmap(ShieldKind.STATE, "", badge))
            style.addImage("light", trafficLight(density.density))
            style.addImage("crossing", railCrossing(density.density))
            // Above street names, so a name never hides the blue line. City names stay on top.
            val top = style.layers.firstOrNull { it.id == "water-name" }?.id
            // Under the street names, so those stay readable
            val labels = style.layers.firstOrNull { it.id == "traffic" } ?: style.layers.firstOrNull { it is SymbolLayer }
            addLaneLayers(style, labels?.id, night)
            listOf(
                // The choices not picked, in grey under the picked one
                LineLayer("alt-line", "alt").withProperties(
                    PropertyFactory.lineColor(if (mono) 0xFF6E6E6E.toInt() else 0xFFB7C3D6.toInt()), PropertyFactory.lineCap("round"), PropertyFactory.lineJoin("round"),
                    PropertyFactory.lineWidth(7f), PropertyFactory.lineOpacity(0.9f),
                ),
                line("route-case", if (mono) 0xFF41444A.toInt() else 0xFF123E93.toInt(), 1.55f),
                line("route-line", if (mono) 0xFFF5F6F8.toInt() else 0xFF367FFF.toInt(), 1.16f),
                // Slow stretches of your own route, painted over its line
                line("route-jams", 0xFFFFC400.toInt(), 1.16f, "jams").withProperties(
                    PropertyFactory.lineColor(Expression.match(Expression.get("heavy"), Expression.color(0xFFFFC400.toInt()), Expression.stop("yes", Expression.color(0xFFFF3B30.toInt())))),
                ),
                SymbolLayer("route-direction", "route").withProperties(
                    PropertyFactory.symbolPlacement("line"), PropertyFactory.symbolSpacing(155f),
                    PropertyFactory.iconImage("route-chevron"), PropertyFactory.iconKeepUpright(false),
                    PropertyFactory.iconRotationAlignment("map"), PropertyFactory.iconPitchAlignment("map"),
                    PropertyFactory.iconIgnorePlacement(true), PropertyFactory.iconPadding(1f),
                ).apply { minZoom = 15f },
                CircleLayer("turn", "turn").withProperties(
                    PropertyFactory.circleRadius(11f), PropertyFactory.circleColor(0xFFFFFFFF.toInt()),
                    PropertyFactory.circleStrokeColor(if (mono) 0xFF000000.toInt() else 0xFF0B1F3D.toInt()), PropertyFactory.circleStrokeWidth(4f),
                ),
                CircleLayer("dest", "dest").withProperties(
                    PropertyFactory.circleRadius(9f), PropertyFactory.circleColor(s.accent.toInt()),
                    PropertyFactory.circleStrokeColor(0xFFFFFFFF.toInt()), PropertyFactory.circleStrokeWidth(4f),
                ),
            ).forEach { if (top != null) style.addLayerBelow(it, top) else style.addLayer(it) }
            // Road number signs along highways, like the ones beside the road
            style.addLayer(SymbolLayer("shields", "omt").apply {
                sourceLayer = "transportation_name"
                minZoom = 9f
                setFilter(Expression.all(
                    Expression.has("ref"),
                    Expression.match(Expression.get("network"), Expression.literal(false),
                        Expression.stop("us-interstate", true), Expression.stop("us-highway", true)),
                ))
            }.withProperties(
                PropertyFactory.symbolPlacement("line"), PropertyFactory.symbolSpacing(420f),
                PropertyFactory.iconImage(Expression.concat(Expression.literal("shield-"), Expression.get("network"))),
                PropertyFactory.iconRotationAlignment("viewport"), PropertyFactory.textRotationAlignment("viewport"),
                PropertyFactory.textField(Expression.get("ref")), PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
                PropertyFactory.textSize(9.5f),
                PropertyFactory.textColor(Expression.match(Expression.get("network"), Expression.color(0xFF000000.toInt()),
                    Expression.stop("us-interstate", Expression.color(0xFFFFFFFF.toInt())))),
            ))
            // State roads on their own layer: the sign, ink and number's place change with the state
            style.addLayer(SymbolLayer("state-shields", "omt").apply {
                sourceLayer = "transportation_name"
                minZoom = 9f
                setFilter(Expression.all(
                    Expression.has("ref"),
                    Expression.match(Expression.get("network"), Expression.literal(false), Expression.stop("us-state", true)),
                ))
            }.withProperties(
                PropertyFactory.symbolPlacement("line"), PropertyFactory.symbolSpacing(420f),
                PropertyFactory.iconImage("shield-us-state"),
                PropertyFactory.iconRotationAlignment("viewport"), PropertyFactory.textRotationAlignment("viewport"),
                PropertyFactory.textField(Expression.get("ref")), PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
                PropertyFactory.textSize(9.5f), PropertyFactory.textColor(0xFF000000.toInt()),
            ))
            // Close in only. Signs that would sit on top of each other show once.
            style.addLayer(SymbolLayer("signs", "signs").withProperties(
                PropertyFactory.iconImage(Expression.get("kind")), PropertyFactory.iconPadding(6f),
                PropertyFactory.iconPitchAlignment("viewport"),
            ).apply { minZoom = 15.8f })
            // The place to steer by: a soft glow, an arrow pointing down at it, and its name
            style.addLayer(CircleLayer("landmark-glow", "landmark").withProperties(
                PropertyFactory.circleRadius(30f), PropertyFactory.circleColor(s.accent.toInt()),
                PropertyFactory.circleOpacity(0.35f), PropertyFactory.circleBlur(0.6f),
            ))
            style.addLayer(SymbolLayer("landmark-pin", "landmark").withProperties(
                PropertyFactory.iconImage(Expression.get("kind")), PropertyFactory.iconAnchor("bottom"),
                PropertyFactory.iconAllowOverlap(true), PropertyFactory.iconPitchAlignment("viewport"),
                PropertyFactory.textField(Expression.get("name")), PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
                PropertyFactory.textSize(14f), PropertyFactory.textAnchor("top"), PropertyFactory.textAllowOverlap(true),
                PropertyFactory.textColor(0xFFFFFFFF.toInt()), PropertyFactory.textHaloColor(0xFF101216.toInt()),
                PropertyFactory.textHaloWidth(2f),
            ))
            style.addLayer(SymbolLayer("incident-markers", "incidents").withProperties(
                PropertyFactory.iconImage(Expression.get("kind")),
                PropertyFactory.iconPitchAlignment("viewport"), PropertyFactory.iconAllowOverlap(true),
            ))
            styled++
        }
    }

    val here by DriveState.stateCode.collectAsStateWithLifecycle()
    LaunchedEffect(map, styled, here) {
        val style = map?.style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
        val layer = style.getLayer("state-shields") ?: return@LaunchedEffect
        val badge = (27 * density.density).toInt().coerceAtLeast(27)
        val sign = if (here == "TX") null else STATE_SIGNS[here]
        val own = sign?.let { stateBitmap(context, here, "", badge) }
        style.addImage("shield-us-state", own ?: shieldBitmap(ShieldKind.STATE, "", badge, here))
        // Offsets are in text heights: the badge is 27 across and the number 9.5
        val offset = if (own == null) arrayOf(0f, 0f)
            else arrayOf((sign.left - sign.right) / 2 * 27f / 9.5f, (sign.top - sign.bottom) / 2 * 27f / 9.5f)
        layer.setProperties(PropertyFactory.textOffset(offset), PropertyFactory.textColor((sign?.ink ?: 0xFF000000).toInt()))
    }

    // Fetch only while visible, off the GPS and UI threads. Reuse the collection on style reload.
    var details by remember { mutableStateOf<FeatureCollection?>(null) }
    LaunchedEffect(lifecycle) {
        var center: com.driveos.data.Fix? = null
        var retryAfter = 0L
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            DriveState.fix.collect { f ->
                if (f == null || f.accuracy > 35f || f.mph > 46f) return@collect
                val now = android.os.SystemClock.elapsedRealtime()
                if (now < retryAfter || center?.let { StreetDetail.distance(it, f) < 315 } == true) return@collect
                retryAfter = now + 30000
                val result = withContext(Dispatchers.IO) { runCatching { StreetDetail.load(f) }.getOrNull() }
                if (result == null) retryAfter = now + 90000 else {
                    center = f
                    details = result
                }
            }
        }
    }
    LaunchedEffect(map, styled, details) {
        val src = map?.style?.takeIf { it.isFullyLoaded }?.getSourceAs<GeoJsonSource>("road-detail")
        details?.let { src?.setGeoJson(it) }
    }

    // Logos for known places, fetched once and reused when the style reloads
    var logos by remember { mutableStateOf(emptyMap<String, Bitmap>()) }
    LaunchedEffect(map, styled) {
        if (logos.isEmpty()) logos = withContext(Dispatchers.IO) { BrandLogos.load(context.applicationContext, density.density) }
        map?.style?.takeIf { it.isFullyLoaded }?.let { BrandLogos.show(it, logos) }
    }

    val pin by MapAddress.selected.collectAsStateWithLifecycle()
    LaunchedEffect(map,styled,pin) {
        val source = map?.style?.takeIf { it.isFullyLoaded }?.getSourceAs<GeoJsonSource>("selected-place") ?: return@LaunchedEffect
        val point = pin
        if (point == null) source.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
        else source.setGeoJson(Point.fromLngLat(point.lon,point.lat))
    }

    val incidents by RoadIncidents.signs.collectAsStateWithLifecycle()
    LaunchedEffect(map, styled, incidents, s.incidentSigns) {
        val src = map?.style?.takeIf { it.isFullyLoaded }?.getSourceAs<GeoJsonSource>("incidents") ?: return@LaunchedEffect
        val visible = if (s.incidentSigns) incidents else emptyList()
        src.setGeoJson(FeatureCollection.fromFeatures(visible.asReversed().map { sign ->
            Feature.fromGeometry(Point.fromLngLat(sign.lon, sign.lat)).apply { addStringProperty("kind", sign.kind) }
        }))
    }

    LaunchedEffect(map, styled, navigating) {
        map?.style?.takeIf { it.isFullyLoaded }?.let { showLanes(it, navigating) }
    }
    val lanes by SpeedLimitRepo.laneRoads.collectAsStateWithLifecycle()
    LaunchedEffect(map, styled, lanes) {
        val src = map?.style?.takeIf { it.isFullyLoaded }?.getSourceAs<GeoJsonSource>("lanes") ?: return@LaunchedEffect
        src.setGeoJson(laneFeatures(lanes))
    }

    val signs by DriveState.roadSigns.collectAsStateWithLifecycle()
    LaunchedEffect(map, styled, signs) {
        val src = map?.style?.takeIf { it.isFullyLoaded }?.getSourceAs<GeoJsonSource>("signs") ?: return@LaunchedEffect
        src.setGeoJson(FeatureCollection.fromFeatures(signs.map { sign ->
            Feature.fromGeometry(Point.fromLngLat(sign.lon, sign.lat)).apply { addStringProperty("kind", sign.kind) }
        }))
    }

    // Blue route line and destination dot
    val choosing = preview
    val route = if (choosing != null) choosing.options.getOrNull(choosing.selected) else nav?.route
    val others = choosing?.options?.filterIndexed { i, _ -> i != choosing.selected }.orEmpty()
    LaunchedEffect(map, styled, others) {
        val src = map?.style?.takeIf { it.isFullyLoaded }?.getSourceAs<GeoJsonSource>("alt") ?: return@LaunchedEffect
        src.setGeoJson(FeatureCollection.fromFeatures(others.map { r ->
            Feature.fromGeometry(LineString.fromLngLats(r.lats.indices.map { Point.fromLngLat(r.lons[it], r.lats[it]) }))
        }))
    }
    // Zoom out until every choice fits beside the list, north up, so you can see where each one goes
    val choices = choosing?.options.orEmpty()
    LaunchedEffect(map, choices) {
        val m = map ?: return@LaunchedEffect
        if (choices.isEmpty()) return@LaunchedEffect
        MapUi.follow.value = false
        val bounds = org.maplibre.android.geometry.LatLngBounds.Builder()
        choices.forEach { r -> r.lats.indices.forEach { bounds.include(LatLng(r.lats[it], r.lons[it])) } }
        DriveState.fix.value?.let { bounds.include(LatLng(it.lat, it.lon)) }
        fun px(v: Int) = with(density) { v.dp.roundToPx() }
        m.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(m.cameraPosition).tilt(0.0).bearing(0.0).padding(0.0, 0.0, 0.0, 0.0).build()))
        m.easeCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(), px(450), px(170), px(90), px(140)), 800)
    }
    // Back to the car when the choosing is over
    var wasChoosing by remember { mutableStateOf(false) }
    LaunchedEffect(choosing != null) {
        if (choosing == null && wasChoosing) MapUi.follow.value = true
        wasChoosing = choosing != null
    }
    // Only the road still ahead is drawn. It starts a moment back, where the gliding car is right now.
    val driven = nav?.takeIf { choosing == null && it.route === route }?.let { n ->
        val r = n.route ?: return@let null
        (r.meters - n.remainM - (fix?.speedMps ?: 0f) * 0.7).coerceAtLeast(0.0)
    } ?: 0.0
    LaunchedEffect(map, styled, route, driven) {
        val style = map?.style ?: return@LaunchedEffect
        if (styled == 0 || !style.isFullyLoaded) return@LaunchedEffect
        val pts = route?.let { r -> ahead(r, driven) }.orEmpty()
        val empty = FeatureCollection.fromFeatures(emptyList<Feature>())
        style.getSourceAs<GeoJsonSource>("route")?.let { if (pts.isEmpty()) it.setGeoJson(empty) else it.setGeoJson(LineString.fromLngLats(pts)) }
        style.getSourceAs<GeoJsonSource>("dest")?.let { if (route == null) it.setGeoJson(empty) else it.setGeoJson(Point.fromLngLat(route.lons.last(), route.lats.last())) }
    }

    // With a destination only your own route shows traffic. Driving freely, every road does.
    val ownTraffic = route?.live == true
    LaunchedEffect(map, styled, ownTraffic) {
        map?.style?.takeIf { it.isFullyLoaded }?.getLayer("traffic")
            ?.setProperties(PropertyFactory.visibility(if (ownTraffic) "none" else "visible"))
    }
    LaunchedEffect(map, styled, route, driven) {
        val src = map?.style?.takeIf { it.isFullyLoaded }?.getSourceAs<GeoJsonSource>("jams") ?: return@LaunchedEffect
        val r = route
        src.setGeoJson(FeatureCollection.fromFeatures(r?.jams.orEmpty().filter { it.to > driven + 5 }.map { jam ->
            val pts = stretch(r!!, maxOf(jam.from, driven), jam.to)
            Feature.fromGeometry(LineString.fromLngLats(pts)).apply { addStringProperty("heavy", if (r.red(jam)) "yes" else "no") }
        }))
    }

    val mark by Landmarks.current.collectAsStateWithLifecycle()
    LaunchedEffect(map, styled, mark) {
        val src = map?.style?.takeIf { it.isFullyLoaded }?.getSourceAs<GeoJsonSource>("landmark") ?: return@LaunchedEffect
        val m = mark
        if (m == null) src.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
        else src.setGeoJson(Feature.fromGeometry(Point.fromLngLat(m.lon, m.lat)).apply {
            addStringProperty("kind", if (m.light) "landmark-light" else "landmark-place")
            addStringProperty("name", m.name.replaceFirstChar { it.uppercase() })
        })
    }

    // White dot where the next turn is
    val turnAt = nav?.takeIf { choosing == null }?.let { n -> n.route?.steps?.getOrNull(n.stepIndex)?.takeIf { it.turn != Turn.ARRIVE }?.at }
    LaunchedEffect(map, styled, route, turnAt) {
        val src = map?.style?.takeIf { it.isFullyLoaded }?.getSourceAs<GeoJsonSource>("turn") ?: return@LaunchedEffect
        val i = if (route == null || turnAt == null) -1 else route.along.indexOfFirst { it >= turnAt - 1 }
        if (i < 0 || route == null) src.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
        else src.setGeoJson(Point.fromLngLat(route.lons[i], route.lats[i]))
    }

    val immersive = s.immersiveNavigation && navigating && follow && choosing == null &&
        nav?.arrived == false && route != null

    // Let the line show through foreground towers. Restore the exact theme expression
    // on leaving follow mode without reloading the map or altering other themes.
    DisposableEffect(map, styled, immersive) {
        val style = map?.style?.takeIf { immersive && it.isFullyLoaded }
        val buildings = style?.getLayerAs<FillExtrusionLayer>("buildings")
        val original = buildings?.fillExtrusionOpacity?.expression
        if (original != null) {
            buildings.setProperties(PropertyFactory.fillExtrusionOpacity(Expression.interpolate(
                Expression.linear(), Expression.zoom(), Expression.stop(15, 0.55f),
                Expression.stop(17, 0.78f), Expression.stop(19, 0.68f), Expression.stop(20, 0.61f),
            )))
        }
        onDispose {
            if (original != null && style?.isFullyLoaded == true && map?.style === style) {
                buildings?.setProperties(PropertyFactory.fillExtrusionOpacity(original))
            }
        }
    }

    // Without a route: flat buildings, so streets and names are easy to read, and lights and stop signs only close in
    DisposableEffect(map, styled, navigating) {
        val style = map?.style?.takeIf { !navigating && it.isFullyLoaded }
        val buildings = style?.getLayerAs<FillExtrusionLayer>("buildings")
        val height = buildings?.fillExtrusionHeight?.expression
        val opacity = buildings?.fillExtrusionOpacity?.expression
        buildings?.setProperties(PropertyFactory.fillExtrusionHeight(0f), PropertyFactory.fillExtrusionOpacity(0.75f))
        style?.getLayer("signs")?.minZoom = 16.5f
        onDispose {
            if (style?.isFullyLoaded == true && map?.style === style) {
                if (height != null) buildings?.setProperties(PropertyFactory.fillExtrusionHeight(height))
                if (opacity != null) buildings?.setProperties(PropertyFactory.fillExtrusionOpacity(opacity))
                style.getLayer("signs")?.minZoom = 15.8f
            }
        }
    }

    // Move with the car
    LaunchedEffect(map, fix, route, follow, navigating, s.headingUp, s.zoomWithSpeed, s.mapZoom, s.carX, s.carY, choosing != null, immersive) {
        val m = map ?: return@LaunchedEffect
        val f = fix ?: return@LaunchedEffect
        val line = nav?.route?.takeIf { choosing == null }?.let { it.lats to it.lons }
        val at = RoadSnap.snap(f, line)
        spot[0] = at
        if (f.hasBearing && f.speedMps > 1f) lastBearing[0] = at.bearing ?: f.bearing
        else if (f.speedMps < 1f && route != null && nav?.stepIndex == 0) {
            // Parked at the start of a route: face the way it leaves, since GPS can't tell which way the car points
            val i = route.along.indexOfFirst { it > 25 }.coerceAtLeast(1)
            val o = FloatArray(2)
            android.location.Location.distanceBetween(route.lats[0], route.lons[0], route.lats[i], route.lons[i], o)
            lastBearing[0] = (o[1] + 360) % 360
        }
        if (!follow || choosing != null) { updateMarker(m); return@LaunchedEffect }

        // With a route: close in, facing the way you drive, car low in the middle so the road ahead fills the screen
        val toTurn = nav?.takeIf { navigating && !it.arrived && it.route != null }?.toNextM
        // With "zoom with speed" off the map keeps one distance, and still closes in for turns
        val view = SmartZoom.view(if (s.zoomWithSpeed) f.mph else 30f, if (s.zoomWithSpeed) DriveState.speedLimitMph.value else null, toTurn)
        val frame = if (immersive && toTurn != null) ImmersiveView.frame(
            if (s.zoomWithSpeed) f.mph else 30f, toTurn, s.mapZoom, s.carY
        ) else null
        val wanted = frame?.zoom ?: (view.zoom + if (navigating) s.mapZoom.coerceIn(-4f, 1f) - 0.5f else s.mapZoom.coerceIn(-4f, 2f))
        // Without a route, leave the zoom alone for small speed changes so the map doesn't keep breathing
        val zoom = if (!navigating && placed && kotlin.math.abs(wanted - m.cameraPosition.zoom) < 0.25) m.cameraPosition.zoom else wanted
        val headingUp = s.headingUp || navigating
        // The car sits in the middle of the screen, moved by however much Settings says
        val dx = s.carX / 100.0 * mapView.width * 0.3
        val dy = (frame?.verticalOffset ?: (s.carY / 100.0 * 0.3)) * mapView.height
        val heading = if (headingUp) lastBearing[0].toDouble() else 0.0
        val guidance = nav
        val bearing = if (frame != null && route != null && guidance != null && f.accuracy <= 35f)
            ImmersiveView.bearing(route, guidance.remainM, f.speedMps, heading) else heading
        val pad = doubleArrayOf(maxOf(0.0, 2 * dx), maxOf(0.0, 2 * dy), maxOf(0.0, -2 * dx), maxOf(0.0, -2 * dy))
        val pos = CameraPosition.Builder()
            .target(LatLng(at.lat, at.lon))
            .zoom(zoom)
            .bearing(bearing)
            .tilt(frame?.pitch ?: if (navigating) 55.0 - view.turning * 12 else if (headingUp) 35.0 else 0.0)
            .padding(pad)
            .build()
        val update = CameraUpdateFactory.newCameraPosition(pos)
        if (!placed) { placed = true; m.moveCamera(update) } else {
            // Glide for as long as the GPS takes to send the next reading, so the map doesn't stop and start
            val gap = f.time - lastFixTime[0]
            m.easeCamera(update, if (gap in 1..2000) (gap * 1.15).toInt().coerceIn(400, 2000) else 1100, false)
        }
        lastFixTime[0] = f.time
        updateMarker(m)
    }

    val viewers by com.driveos.service.ShareRepo.status.collectAsStateWithLifecycle()
    LaunchedEffect(map, viewers) { map?.let { updateMarker(it) } }
    // Show a viewer and the car together
    val focus by com.driveos.service.ShareRepo.focus.collectAsStateWithLifecycle()
    LaunchedEffect(map, focus) {
        val m = map ?: return@LaunchedEffect
        val (lat, lon) = focus ?: return@LaunchedEffect
        val car = DriveState.fix.value
        fun px(v: Int) = with(density) { v.dp.roundToPx() }
        val away = FloatArray(1)
        if (car != null) android.location.Location.distanceBetween(car.lat, car.lon, lat, lon, away)
        m.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(m.cameraPosition).tilt(0.0).bearing(0.0).padding(0.0, 0.0, 0.0, 0.0).build()))
        if (car == null || away[0] < 80f) m.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), 16.0), 800)
        else m.easeCamera(CameraUpdateFactory.newLatLngBounds(org.maplibre.android.geometry.LatLngBounds.Builder()
            .include(LatLng(lat, lon)).include(LatLng(car.lat, car.lon)).build(), px(200), px(170), px(500), px(160)), 800)
        com.driveos.service.ShareRepo.focus.value = null
    }

    // Come back to the car after 20 s if you panned away while driving
    LaunchedEffect(follow) {
        while (!follow) {
            delay(20_000)
            if ((DriveState.fix.value?.mph ?: 0f) > 5f && NavRepo.preview.value == null) MapUi.follow.value = true
        }
    }

    var eyeReady by remember { mutableStateOf(false) }
    val pinned by MapAddress.selected.collectAsStateWithLifecycle()
    // Looking around the map, choosing a route or a pinned place always shows the map itself
    val eye = s.driverView && follow && choosing == null && pinned == null && fix != null
    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
        val m = map
        val accent = LocalAccent.current
        if (eye && m != null) DriverView(m, night, route, { lastBearing[0] }, accent) { eyeReady = it }
        // Soft shade at the edges so the cards melt into the map
        val right by animateFloatAsState(if (panelOpen) 0.7f else 0f, tween(300), label = "shade")
        Canvas(Modifier.fillMaxSize()) {
            val w = 460.dp.toPx()
            drawRect(Brush.horizontalGradient(listOf(Color(0x8C06080A), Color.Transparent), 0f, w), size = Size(w, size.height))
            drawRect(
                Brush.horizontalGradient(listOf(Color.Transparent, Color(0xFF06080A).copy(alpha = right)), size.width - w * 1.3f, size.width),
                topLeft = Offset(size.width - w * 1.3f, 0f), size = Size(w * 1.3f, size.height),
            )
        }
        val px by MapUi.markerPx.collectAsStateWithLifecycle()
        val rot by MapUi.markerRotation.collectAsStateWithLifecycle()
        val p = px
        if (p != null && fix != null && !(eye && eyeReady)) {
            val box = 140.dp
            val half = with(density) { box.toPx() / 2 }
            Marker(
                s,
                Modifier
                    .offset { IntOffset((p.x - half).roundToInt(), (p.y - half).roundToInt()) }
                    .size(box)
                    .rotate(rot),
            )
        }
        if (!(eye && eyeReady)) peoplePx.forEach { (who, at) ->
            androidx.compose.foundation.layout.Column(
                Modifier.offset { IntOffset((at.x - 40.dp.toPx()).roundToInt(), (at.y - 34.dp.toPx()).roundToInt()) }.size(80.dp, 60.dp),
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
            ) {
                Icon(Ic.person, who, tint = LocalAccent.current, modifier = Modifier.size(34.dp))
                T(who, 13, maxLines = 1)
            }
        }
        parkedPx?.takeUnless { eye && eyeReady }?.let { parked ->
            Icon(Ic.pin, "Parked car", tint = LocalAccent.current, modifier = Modifier.offset { IntOffset((parked.x - 16.dp.toPx()).roundToInt(), (parked.y - 32.dp.toPx()).roundToInt()) }.size(32.dp))
        }
    }
}

/** The car, arrow or dot. Also used as the preview in Settings. */
@Composable
fun Marker(s: AppSettings, modifier: Modifier = Modifier) {
    val color = Color(s.markerColor)
    val accent = LocalAccent.current
    Canvas(modifier) {
        val k = density * s.markerSize / 100f * 0.75f
        drawCircle(accent.copy(alpha = 0.18f), radius = 46f * k)
        translate(size.width / 2, size.height / 2) {
            scale(k, k, pivot = Offset.Zero) {
                when (s.markerShape) {
                    "Arrow" -> drawArrow(color)
                    "Dot" -> {
                        drawCircle(Color.White, 19f, Offset.Zero)
                        drawCircle(color, 14f, Offset.Zero)
                    }
                    else -> drawCar(color)
                }
            }
        }
    }
}

private fun DrawScope.drawArrow(color: Color) {
    val p = Path().apply { moveTo(0f, -30f); lineTo(22f, 24f); lineTo(0f, 13f); lineTo(-22f, 24f); close() }
    drawPath(p, color)
    drawPath(p, Color.White, style = Stroke(3f, join = StrokeJoin.Round))
}

private fun DrawScope.drawCar(color: Color) {
    val dark = lerp(color, Color.Black, 0.45f)
    val light = lerp(color, Color.White, 0.3f)
    // Soft shadow on the road
    for (i in 3 downTo 1) {
        drawRoundRect(Color.Black.copy(alpha = 0.13f), Offset(-18f - i * 2, -32f - i * 2 + 5), Size(36f + i * 4, 68f + i * 4), CornerRadius(16f + i * 2))
    }
    // Wheels and mirrors
    listOf(-20f to -24f, 15f to -24f, -20f to 13f, 15f to 13f).forEach { (x, y) ->
        drawRoundRect(Color(0xFF07090B), Offset(x, y), Size(5f, 13f), CornerRadius(2f))
    }
    drawRoundRect(dark, Offset(-22f, -12f), Size(7f, 4f), CornerRadius(2f))
    drawRoundRect(dark, Offset(15f, -12f), Size(7f, 4f), CornerRadius(2f))
    // Body: rounded nose, lit along the middle
    val body = Path().apply {
        moveTo(0f, -36f)
        cubicTo(11f, -36f, 16f, -31f, 17f, -22f)
        lineTo(18f, 24f)
        cubicTo(18f, 33f, 12f, 35f, 0f, 35f)
        cubicTo(-12f, 35f, -18f, 33f, -18f, 24f)
        lineTo(-17f, -22f)
        cubicTo(-16f, -31f, -11f, -36f, 0f, -36f)
        close()
    }
    drawPath(body, Brush.horizontalGradient(0f to dark, 0.3f to color, 0.5f to light, 0.7f to color, 1f to dark, startX = -18f, endX = 18f))
    drawPath(body, Color.White.copy(alpha = 0.8f), style = Stroke(1.5f))
    // Glass
    val glass = Brush.verticalGradient(listOf(Color(0xFF3A4757), Color(0xFF0D1117)), startY = -17f, endY = 26f)
    drawPath(Path().apply { moveTo(-13f, -14f); quadraticTo(0f, -21f, 13f, -14f); lineTo(10f, -3f); lineTo(-10f, -3f); close() }, glass)
    drawPath(Path().apply { moveTo(-10f, 17f); lineTo(10f, 17f); lineTo(12f, 25f); quadraticTo(0f, 29f, -12f, 25f); close() }, glass)
    drawPath(Path().apply { moveTo(-14f, -10f); lineTo(-11f, -2f); lineTo(-11f, 16f); lineTo(-14f, 21f); close() }, glass)
    drawPath(Path().apply { moveTo(14f, -10f); lineTo(11f, -2f); lineTo(11f, 16f); lineTo(14f, 21f); close() }, glass)
    // Roof
    drawRoundRect(Brush.verticalGradient(listOf(light, color), startY = -3f, endY = 17f), Offset(-10f, -3f), Size(20f, 20f), CornerRadius(4f))
    // Head and tail lights
    drawRoundRect(Color(0xFFFFF3D6), Offset(-13f, -33f), Size(7f, 3f), CornerRadius(1.5f))
    drawRoundRect(Color(0xFFFFF3D6), Offset(6f, -33f), Size(7f, 3f), CornerRadius(1.5f))
    drawRoundRect(Color(0xFFFF3B30), Offset(-14f, 30f), Size(8f, 3f), CornerRadius(1.5f))
    drawRoundRect(Color(0xFFFF3B30), Offset(6f, 30f), Size(8f, 3f), CornerRadius(1.5f))
}

/** Credit the map data licenses require: a small "i" that shows the names when tapped. Also in Settings > About. */
@Composable
fun MapCredit(s: AppSettings, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(open) { if (open) { delay(5000); open = false } }
    Row(modifier.tap("Map credits") { open = !open }, verticalAlignment = Alignment.CenterVertically) {
        if (open) T(
            "OpenFreeMap © OpenMapTiles Data from OpenStreetMap" + if (trafficOn(s)) " · Traffic © TomTom" else "",
            11, Color(0xFFC4CBD3),
            modifier = Modifier.padding(end = 6.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xCC0B0D10)).padding(horizontal = 8.dp, vertical = 3.dp),
        )
        // The touch area is larger than the dot, so it is easy to hit
        Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(16.dp).clip(CircleShape).background(Color(0x990B0D10)), contentAlignment = Alignment.Center) {
                T("i", 11, Color(0xFFC4CBD3), FontWeight.Bold)
            }
        }
    }
}

/** The points of [r] from [from] meters along it to the end. */
private fun ahead(r: Route, from: Double): List<Point> {
    val next = r.along.indexOfFirst { it > from }
    if (next < 0) return emptyList()
    val out = ArrayList<Point>(r.lats.size - next + 1)
    if (next > 0) {
        val t = (from - r.along[next - 1]) / (r.along[next] - r.along[next - 1])
        out += Point.fromLngLat(r.lons[next - 1] + t * (r.lons[next] - r.lons[next - 1]), r.lats[next - 1] + t * (r.lats[next] - r.lats[next - 1]))
    }
    for (i in next until r.lats.size) out += Point.fromLngLat(r.lons[i], r.lats[i])
    return if (out.size < 2) emptyList() else out
}

/** A small red octagon with STOP on it. */
/** A badge with an arrow under it, standing on the landmark. */
private fun landmarkPin(density: Float, accent: Int, light: Boolean): Bitmap {
    val w = (44 * density).toInt(); val h = (60 * density).toInt()
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val u = w / 44f
    val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    p.color = 0xFFFFFFFF.toInt(); c.drawCircle(22 * u, 22 * u, 21 * u, p)
    c.drawPath(android.graphics.Path().apply { moveTo(11 * u, 39 * u); lineTo(33 * u, 39 * u); lineTo(22 * u, 59 * u); close() }, p)
    p.color = accent; c.drawCircle(22 * u, 22 * u, 18 * u, p)
    if (light) {
        p.color = 0xFF101216.toInt(); c.drawRoundRect(15 * u, 8 * u, 29 * u, 36 * u, 6 * u, 6 * u, p)
        listOf(0xFFE5484D, 0xFFF5A524, 0xFF2FBF71).forEachIndexed { i, color ->
            p.color = color.toInt(); c.drawCircle(22 * u, (13.5f + i * 8.5f) * u, 3.4f * u, p)
        }
    } else {
        p.color = 0xFFFFFFFF.toInt()
        c.drawPath(android.graphics.Path().apply {
            for (i in 0 until 10) {
                val a = Math.toRadians(i * 36.0 - 90); val r = if (i % 2 == 0) 12.0 else 5.0
                val x = ((22 + r * Math.cos(a)) * u).toFloat(); val y = ((22 + r * Math.sin(a)) * u).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }, p)
    }
    return bmp
}

private fun stopSign(density: Float): Bitmap {
    val px = (19 * density).toInt().coerceAtLeast(19)
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    fun octagon(r: Float) = android.graphics.Path().apply {
        for (i in 0 until 8) {
            val a = Math.toRadians(22.5 + i * 45)
            val x = px / 2f + r * cos(a).toFloat(); val y = px / 2f + r * sin(a).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = 0xFFFFFFFF.toInt(); c.drawPath(octagon(px * 0.5f), paint)
    paint.color = 0xFFD32F2F.toInt(); c.drawPath(octagon(px * 0.43f), paint)
    paint.color = 0xFFFFFFFF.toInt(); paint.textSize = px * 0.29f; paint.textAlign = Paint.Align.CENTER; paint.typeface = Typeface.DEFAULT_BOLD
    c.drawText("STOP", px / 2f, px / 2f - (paint.ascent() + paint.descent()) / 2, paint)
    return bmp
}

/** A traffic light: red, amber and green on a dark body. */
private fun trafficLight(density: Float): Bitmap {
    val w = (10 * density).toInt().coerceAtLeast(10); val h = w * 2 + w / 3
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val line = w * 0.08f
    paint.color = 0xFFC9CED6.toInt(); c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), w * 0.35f, w * 0.35f, paint)
    paint.color = 0xFF15171A.toInt(); c.drawRoundRect(RectF(line, line, w - line, h - line), w * 0.3f, w * 0.3f, paint)
    listOf(0xFFFF5247.toInt(), 0xFFFFB020.toInt(), 0xFF37D67A.toInt()).forEachIndexed { i, color ->
        paint.color = color
        c.drawCircle(w / 2f, h * (0.2f + 0.3f * i), w * 0.24f, paint)
    }
    return bmp
}

/** A yellow round sign with a black cross: the road goes over train tracks here. */
private fun railCrossing(density: Float): Bitmap {
    val px = (24 * density).toInt().coerceAtLeast(24)
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = 0xFF15171A.toInt(); c.drawCircle(px / 2f, px / 2f, px * 0.5f, paint)
    paint.color = 0xFFFFCC33.toInt(); c.drawCircle(px / 2f, px / 2f, px * 0.44f, paint)
    paint.color = 0xFF15171A.toInt(); paint.strokeWidth = px * 0.11f
    c.drawLine(px * 0.24f, px * 0.24f, px * 0.76f, px * 0.76f, paint)
    c.drawLine(px * 0.76f, px * 0.24f, px * 0.24f, px * 0.76f, paint)
    return bmp
}

/** The part of a route's line between two distances from its start. */
private fun stretch(r: Route, from: Double, to: Double): List<Point> {
    val out = ArrayList<Point>()
    for (i in 0 until r.lats.size - 1) {
        val a = r.along[i]
        val b = r.along[i + 1]
        if (b <= from || a >= to || b <= a) continue
        fun at(d: Double): Point {
            val t = ((d - a) / (b - a)).coerceIn(0.0, 1.0)
            return Point.fromLngLat(r.lons[i] + (r.lons[i + 1] - r.lons[i]) * t, r.lats[i] + (r.lats[i + 1] - r.lats[i]) * t)
        }
        if (out.isEmpty()) out += at(from)
        out += at(to)
    }
    return out
}

private fun incidentIcon(density: Float, closed: Boolean): Bitmap {
    val px = (38 * density).roundToInt().coerceAtLeast(32)
    val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    canvas.scale(px / 40f, px / 40f)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    if (closed) {
        paint.color = android.graphics.Color.WHITE
        canvas.drawCircle(20f, 20f, 19f, paint)
        paint.color = 0xFFE22C31.toInt()
        canvas.drawCircle(20f, 20f, 17f, paint)
        paint.color = android.graphics.Color.WHITE
        canvas.drawRoundRect(8f, 17f, 32f, 23f, 1f, 1f, paint)
    } else {
        canvas.save()
        canvas.rotate(45f, 20f, 20f)
        paint.color = 0xFF121212.toInt()
        canvas.drawRoundRect(5f, 5f, 35f, 35f, 4f, 4f, paint)
        paint.color = 0xFFFF961E.toInt()
        canvas.drawRoundRect(7f, 7f, 33f, 33f, 3f, 3f, paint)
        canvas.restore()
        paint.color = 0xFF121212.toInt()
        canvas.drawCircle(20f, 10f, 2.6f, paint)
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 3f
        canvas.drawLines(floatArrayOf(18f,14f,14f,21f, 14f,21f,12f,27f, 14f,21f,19f,23f,
            19f,23f,19f,29f, 18f,14f,22f,19f, 13f,15f,27f,25f, 24f,26f,29f,26f), paint)
    }
    return bitmap
}

// MapLibre aligns the positive x-axis of a line symbol with the route's point order.
private fun routeChevron(density: Float, mono: Boolean): Bitmap {
    val px = (10 * density).roundToInt().coerceAtLeast(10)
    val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    canvas.scale(px / 10f, px / 10f)
    val path = android.graphics.Path().apply { moveTo(3f, 1.8f); lineTo(6.5f, 5f); lineTo(3f, 8.2f) }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (mono) 0xCC30343C.toInt() else 0xF5FFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2.1f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(path, paint)
    return bitmap
}
