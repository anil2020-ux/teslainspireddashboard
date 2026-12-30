package com.driveos.ui

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.driveos.data.AppSettings
import com.driveos.data.DriveState
import com.driveos.data.Prefs
import com.driveos.data.RoadSign
import com.driveos.service.NavRepo
import com.driveos.service.NavState
import com.driveos.service.RoadSnap
import com.driveos.service.red
import com.driveos.service.Route
import com.driveos.service.Turn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiLineString
import org.maplibre.geojson.MultiPolygon
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

/*
 * The drive seen from high behind the car: the car on the road, the way to go running out ahead, and
 * the lights, stop signs and turn standing up where they are. Drawn from the same buildings and roads
 * the map has loaded, as the map engine can't tilt far enough to show a horizon.
 */

private const val NEAR = 1.2f         // nothing closer than this is drawn
private const val FAR = 380f
private const val CAR_AT = 0.70f      // where the car sits, as a share of the screen height
private const val CAR_SIZE = 1.8f     // drawn larger than life, so it reads at a glance

private class Block(val xy: FloatArray, val height: Float, val cx: Float, val cy: Float, val radius: Float)
private class Road(val xy: FloatArray, val half: Float, val major: Boolean, val oneway: Boolean)
private class Scene(val lat0: Double, val lon0: Double, val blocks: List<Block>, val roads: List<Road>) {
    val kx = cos(Math.toRadians(lat0)) * 111_320.0
    fun x(lon: Double) = ((lon - lon0) * kx).toFloat()
    fun y(lat: Double) = ((lat - lat0) * 110_540.0).toFloat()
}

private class Palette(
    val skyTop: Int, val skyLow: Int, val ground: Int, val asphalt: Int, val kerb: Int,
    val wall: Int, val glass: Int, val white: Int, val yellow: Int,
)

private val dayColors = Palette(
    0xFF6FA8E8.toInt(), 0xFFD6E6F5.toInt(), 0xFFAFB8A6.toInt(), 0xFF5B6068.toInt(), 0xFFDDE0E4.toInt(),
    0xFFD9D6D0.toInt(), 0xFF8BA3BC.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFC94A.toInt(),
)
private val nightColors = Palette(
    0xFF050A18.toInt(), 0xFF2B3D63.toInt(), 0xFF121925.toInt(), 0xFF2C3444.toInt(), 0xFF7C89A3.toInt(),
    0xFF46536B.toInt(), 0xFFF2D58F.toInt(), 0xFFE3E9F4.toInt(), 0xFFE0AE3A.toInt(),
)

/** [heading] is the way the car points. [onReady] says whether there is enough to draw, so the map can stay otherwise. */
@Composable
internal fun DriverView(map: MapLibreMap, night: Boolean, route: Route?, heading: () -> Float, accent: androidx.compose.ui.graphics.Color, onReady: (Boolean) -> Unit) {
    var scene by remember { mutableStateOf<Scene?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val cam = remember { floatArrayOf(Float.NaN, Float.NaN, 0f, 0f) }   // car x, car y, heading, lift for a turn
    val camScene = remember { arrayOfNulls<Scene>(1) }
    val line by rememberUpdatedState(route)
    val ready by rememberUpdatedState(onReady)

    // Take in the streets around the car again as it moves, and as more of the map arrives
    LaunchedEffect(map) {
        var age = 0
        while (true) {
            val f = DriveState.fix.value
            val old = scene
            val moved = old == null || f == null || hypot(old.x(f.lon), old.y(f.lat)) > 70f
            if (f != null && (moved || old.blocks.isEmpty() || age >= 6)) {
                val source = map.style?.takeIf { it.isFullyLoaded }?.getSourceAs<VectorSource>("omt")
                if (source != null) {
                    val buildings = source.querySourceFeatures(arrayOf("building"), null)
                    val streets = source.querySourceFeatures(arrayOf("transportation"), null)
                    val next = withContext(Dispatchers.Default) { build(f.lat, f.lon, buildings, streets) }
                    if (next.roads.isNotEmpty()) { scene = next; age = 0 }
                    else if (moved) scene = null
                    ready(scene != null)
                    tick++
                }
            }
            age++
            delay(1_000)
        }
    }

    // Glide the camera between GPS readings, and redraw only while something moves
    LaunchedEffect(Unit) {
        var last = 0L
        var spotTime = 0L
        var spot: RoadSnap.Spot? = null
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.1f)
                last = now
                val s = scene ?: return@withFrameNanos
                val f = DriveState.fix.value ?: return@withFrameNanos
                if (f.time != spotTime) {
                    spotTime = f.time
                    spot = RoadSnap.snap(f, line?.let { it.lats to it.lons })
                }
                val at = spot ?: return@withFrameNanos
                val want = heading()
                val since = ((System.currentTimeMillis() - f.time) / 1000f).coerceIn(0f, 1.2f)
                val ahead = if (f.speedMps > 1f) f.speedMps * since else 0f
                val rad = Math.toRadians(want.toDouble())
                // Sit in the lane of the street being driven and look down it
                val seat = align(s, s.x(at.lon) + ahead * sin(rad).toFloat(), s.y(at.lat) + ahead * cos(rad).toFloat(), want, f.speedMps > 2f)
                val tx = seat[0]
                val ty = seat[1]
                val face = seat[2]
                // A new scene has a new middle, so carry the camera across to it
                camScene[0]?.takeIf { it !== s }?.let { o ->
                    cam[0] += s.x(o.lon0); cam[1] += s.y(o.lat0)
                }
                camScene[0] = s
                val px = cam[0]; val py = cam[1]; val ph = cam[2]
                if (px.isNaN() || hypot(tx - px, ty - py) > 60f) { cam[0] = tx; cam[1] = ty; cam[2] = face }
                else {
                    val k = (dt * 5f).coerceAtMost(1f)
                    cam[0] += (tx - px) * k
                    cam[1] += (ty - py) * k
                    var turn = (face - ph) % 360f
                    if (turn > 180f) turn -= 360f
                    if (turn < -180f) turn += 360f
                    cam[2] = ph + turn * (dt * 3.5f).coerceAtMost(1f)
                }
                // Climb a little as a turn comes up, to look over the corner
                val nav = NavRepo.nav.value
                val climb = if (nav?.route != null && !nav.arrived) ((220.0 - nav.toNextM) / 140.0).coerceIn(0.0, 1.0).toFloat() else 0f
                val was = cam[3]
                cam[3] += (climb - cam[3]) * (dt * 1.5f).coerceAtMost(1f)
                if (abs(cam[3] - was) > 0.002f) tick++
                if (px.isNaN() || abs(cam[0] - px) > 0.02f || abs(cam[1] - py) > 0.02f || abs(cam[2] - ph) > 0.05f) tick++
            }
        }
    }

    val pen = remember { Pen() }
    val colors = if (night) nightColors else dayColors
    Canvas(Modifier.fillMaxSize()) {
        @Suppress("UNUSED_VARIABLE") val redraw = tick
        val s = scene ?: return@Canvas
        if (cam[0].isNaN()) return@Canvas
        val settings = Prefs.settings.value
        drawIntoCanvas {
            pen.draw(it.nativeCanvas, size.width, size.height, density, s, cam, colors, night, line, NavRepo.nav.value,
                DriveState.roadSigns.value, accent.toArgb(), settings)
        }
    }
}

/** x, y and heading in the right-hand lane of the closest street that runs the way the car does. */
private fun align(s: Scene, x: Float, y: Float, heading: Float, moving: Boolean): FloatArray {
    var best = if (moving) 30f else 60f
    val out = floatArrayOf(x, y, heading)
    for (r in s.roads) {
        var i = 0
        while (i + 3 < r.xy.size) {
            val ax = r.xy[i]; val ay = r.xy[i + 1]; val dx = r.xy[i + 2] - ax; val dy = r.xy[i + 3] - ay
            i += 2
            val len2 = dx * dx + dy * dy
            if (len2 < 1f) continue
            val t = (((x - ax) * dx + (y - ay) * dy) / len2).coerceIn(0f, 1f)
            val px = ax + dx * t; val py = ay + dy * t
            val d = hypot(x - px, y - py)
            if (d >= best) continue
            var dir = Math.toDegrees(atan2(dx.toDouble(), dy.toDouble())).toFloat()
            var off = abs((dir - heading + 540f) % 360f - 180f)
            if (off > 90f) { off = 180f - off; dir += 180f }
            // A cross street at a junction must not turn the view
            if (moving && off > 45f) continue
            val score = d + off * 0.15f + if (r.major) 0f else 4f
            if (score >= best) continue
            best = score
            val rad = Math.toRadians(dir.toDouble())
            val lane = if (r.oneway) 0f else r.half * 0.45f
            out[0] = px + lane * cos(rad).toFloat()
            out[1] = py - lane * sin(rad).toFloat()
            out[2] = (dir + 360f) % 360f
        }
    }
    return out
}

private fun build(lat: Double, lon: Double, buildings: List<Feature>, streets: List<Feature>): Scene {
    val frame = Scene(lat, lon, emptyList(), emptyList())
    fun flat(points: List<Point>): FloatArray {
        val out = FloatArray(points.size * 2)
        points.forEachIndexed { i, p -> out[i * 2] = frame.x(p.longitude()); out[i * 2 + 1] = frame.y(p.latitude()) }
        return out
    }
    val seen = HashSet<Long>()
    val blocks = ArrayList<Block>()
    for (f in buildings) {
        val rings = when (val g = f.geometry()) {
            is Polygon -> listOfNotNull(g.coordinates().firstOrNull())
            is MultiPolygon -> g.coordinates().mapNotNull { it.firstOrNull() }
            else -> emptyList()
        }
        val height = runCatching { f.getNumberProperty("render_height")?.toFloat() }.getOrNull() ?: 6f
        for (ring in rings) {
            if (ring.size < 4) continue
            val xy = flat(ring)
            var cx = 0f; var cy = 0f
            for (i in ring.indices) { cx += xy[i * 2]; cy += xy[i * 2 + 1] }
            cx /= ring.size; cy /= ring.size
            if (hypot(cx, cy) > FAR + 80f) continue
            // The same building comes once from each tile it touches
            if (!seen.add((cx * 2).toLong() * 100_003 + (cy * 2).toLong())) continue
            var radius = 0f
            for (i in ring.indices) radius = maxOf(radius, hypot(xy[i * 2] - cx, xy[i * 2 + 1] - cy))
            blocks.add(Block(xy, height.coerceIn(3.5f, 200f), cx, cy, radius))
        }
    }
    val roads = ArrayList<Road>()
    for (f in streets) {
        if (runCatching { f.getStringProperty("brunnel") }.getOrNull() == "tunnel") continue
        val half = when (runCatching { f.getStringProperty("class") }.getOrNull()) {
            "motorway" -> 8.5f; "trunk" -> 7.5f; "primary" -> 7f; "secondary" -> 6f; "tertiary" -> 5.5f
            "minor" -> 4f; "service" -> 2.6f
            else -> continue
        }
        val oneway = runCatching { f.getNumberProperty("oneway")?.toInt() }.getOrNull().let { it != null && it != 0 }
        val lines = when (val g = f.geometry()) {
            is LineString -> listOf(g.coordinates())
            is MultiLineString -> g.coordinates()
            else -> emptyList()
        }
        for (pts in lines) {
            if (pts.size < 2) continue
            val xy = flat(pts)
            if ((0 until pts.size).none { hypot(xy[it * 2], xy[it * 2 + 1]) < FAR + 120f }) continue
            roads.add(Road(xy, half, half >= 5f, oneway))
        }
    }
    return Scene(lat, lon, blocks, roads)
}

/** Draws one frame. Keeps its paints and buffers so a frame allocates very little. */
private class Pen {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private val path = Path()
    // Points as the camera sees them: across, deep and up
    private val inR = FloatArray(MAX); private val inD = FloatArray(MAX); private val inU = FloatArray(MAX)
    private val outR = FloatArray(MAX * 2); private val outD = FloatArray(MAX * 2); private val outU = FloatArray(MAX * 2)
    private var n = 0

    private var w = 0f; private var h = 0f; private var dp = 1f; private var focal = 0f; private var middle = 0f
    private var camX = 0f; private var camY = 0f; private var sinH = 0f; private var cosH = 1f
    private var high = 16f; private var back = 40f; private var sinP = 0f; private var cosP = 1f

    private fun right(x: Float, y: Float) = (x - camX) * cosH - (y - camY) * sinH
    private fun forward(x: Float, y: Float) = (x - camX) * sinH + (y - camY) * cosH
    private fun depth(f: Float, z: Float) = f * cosP + (high - z) * sinP
    private fun up(f: Float, z: Float) = f * sinP - (high - z) * cosP
    private fun sx(x: Float, y: Float, z: Float) = w / 2 + focal * right(x, y) / depth(forward(x, y), z).coerceAtLeast(NEAR)
    private fun sy(x: Float, y: Float, z: Float): Float {
        val f = forward(x, y)
        return middle - focal * up(f, z) / depth(f, z).coerceAtLeast(NEAR)
    }
    private fun seen(x: Float, y: Float, z: Float) = depth(forward(x, y), z) > NEAR

    private fun begin() { n = 0 }
    private fun add(x: Float, y: Float, z: Float) {
        if (n >= MAX) return
        val f = forward(x, y)
        inR[n] = right(x, y); inD[n] = depth(f, z); inU[n] = up(f, z); n++
    }

    /** Cuts off the part behind the camera, then fills what is left. */
    private fun fillShape(c: android.graphics.Canvas, color: Int) {
        var m = 0
        for (i in 0 until n) {
            val j = (i + 1) % n
            val a = inD[i] >= NEAR; val b = inD[j] >= NEAR
            if (a) { outR[m] = inR[i]; outD[m] = inD[i]; outU[m] = inU[i]; m++ }
            if (a != b) {
                val t = (NEAR - inD[i]) / (inD[j] - inD[i])
                outR[m] = inR[i] + (inR[j] - inR[i]) * t; outD[m] = NEAR; outU[m] = inU[i] + (inU[j] - inU[i]) * t; m++
            }
        }
        if (m < 3) return
        path.rewind()
        for (i in 0 until m) {
            val x = w / 2 + focal * outR[i] / outD[i]; val y = middle - focal * outU[i] / outD[i]
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        fill.color = color
        c.drawPath(path, fill)
    }

    /** A line between two points in the air, where both are in view. */
    private fun edge(c: android.graphics.Canvas, ax: Float, ay: Float, bx: Float, by: Float, z: Float) {
        if (seen(ax, ay, z) && seen(bx, by, z)) c.drawLine(sx(ax, ay, z), sy(ax, ay, z), sx(bx, by, z), sy(bx, by, z), stroke)
    }

    /** An upright line on a wall. */
    private fun edge(c: android.graphics.Canvas, x: Float, y: Float, low: Float, top: Float) {
        if (seen(x, y, low) && seen(x, y, top)) c.drawLine(sx(x, y, low), sy(x, y, low), sx(x, y, top), sy(x, y, top), stroke)
    }

    /** A flat strip on the ground from a to b. */
    private fun strip(c: android.graphics.Canvas, ax: Float, ay: Float, bx: Float, by: Float, half: Float, over: Float, color: Int) {
        val len = hypot(bx - ax, by - ay)
        if (len < 0.05f) return
        val ux = (bx - ax) / len; val uy = (by - ay) / len
        val nx = -uy * half; val ny = ux * half
        begin()
        add(ax - ux * over + nx, ay - uy * over + ny, 0f)
        add(bx + ux * over + nx, by + uy * over + ny, 0f)
        add(bx + ux * over - nx, by + uy * over - ny, 0f)
        add(ax - ux * over - nx, ay - uy * over - ny, 0f)
        fillShape(c, color)
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        fun ch(shift: Int) = (((a ushr shift and 0xFF) * (1 - k) + (b ushr shift and 0xFF) * k).toInt() and 0xFF) shl shift
        return (0xFF shl 24) or ch(16) or ch(8) or ch(0)
    }

    private fun shade(color: Int, k: Float) = mix(0xFF000000.toInt(), color, k)
    private fun fade(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)

    private fun near(x: Float, y: Float, reach: Float): Boolean {
        val f = forward(x, y)
        return f > -reach && f < FAR + reach && abs(right(x, y)) < f.coerceAtLeast(0f) * 1.6f + reach + 30f
    }

    fun draw(c: android.graphics.Canvas, width: Float, height: Float, density: Float, s: Scene, cam: FloatArray, p: Palette, night: Boolean,
             route: Route?, nav: NavState?, signs: List<RoadSign>, accent: Int, settings: AppSettings) {
        w = width; h = height; dp = density
        focal = (w / 2) / tan(Math.toRadians(33.0)).toFloat()
        // High behind the car, higher still for a turn, always with the car at the same spot on screen
        val lift = cam[3]
        high = 16f + 9f * lift
        back = 40f + 6f * lift
        val pitch = Math.toRadians(19.0 + 6.0 * lift).toFloat()
        sinP = sin(pitch); cosP = cos(pitch)
        middle = h * CAR_AT - focal * tan(atan2(high - 1f, back) - pitch)
        val rad = Math.toRadians(cam[2].toDouble()); sinH = sin(rad).toFloat(); cosH = cos(rad).toFloat()
        val carX = cam[0]; val carY = cam[1]
        camX = carX - sinH * back; camY = carY - cosH * back
        val horizon = (middle - focal * tan(pitch)).coerceIn(0f, h)

        fill.color = -1   // a shader takes its see-through from the last color used
        if (horizon > 0f) {
            fill.shader = LinearGradient(0f, 0f, 0f, horizon, p.skyTop, p.skyLow, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, horizon, fill)
        }
        fill.shader = LinearGradient(0f, horizon, 0f, h, mix(p.ground, p.skyLow, 0.7f), p.ground, Shader.TileMode.CLAMP)
        c.drawRect(0f, horizon, w, h, fill)
        fill.shader = null

        // Kerbs for every road first, then the asphalt, so crossings join up cleanly
        for (pass in 0..1) for (r in s.roads) {
            var i = 0
            while (i + 3 < r.xy.size) {
                val ax = r.xy[i]; val ay = r.xy[i + 1]; val bx = r.xy[i + 2]; val by = r.xy[i + 3]
                i += 2
                if (!near((ax + bx) / 2, (ay + by) / 2, hypot(bx - ax, by - ay) / 2 + r.half)) continue
                if (pass == 0) strip(c, ax, ay, bx, by, r.half + 0.7f, r.half * 0.5f, p.kerb)
                else strip(c, ax, ay, bx, by, r.half, r.half * 0.5f, p.asphalt)
            }
        }
        // Painted lines, close by only
        for (r in s.roads) {
            if (!r.major) continue
            var run = 0f
            var i = 0
            while (i + 3 < r.xy.size) {
                val ax = r.xy[i]; val ay = r.xy[i + 1]; val bx = r.xy[i + 2]; val by = r.xy[i + 3]
                i += 2
                val len = hypot(bx - ax, by - ay)
                if (len >= 0.5f && near((ax + bx) / 2, (ay + by) / 2, len / 2)) {
                    val ux = (bx - ax) / len; val uy = (by - ay) / len
                    if (!r.oneway) strip(c, ax, ay, bx, by, 0.16f, 0f, p.yellow)
                    var d = 9f - run % 9f
                    while (d < len) {
                        val x = ax + ux * d; val y = ay + uy * d
                        val f = forward(x, y)
                        if (f > 0f && f < 170f) for (side in floatArrayOf(-0.5f, 0.5f)) {
                            val ox = -uy * r.half * side; val oy = ux * r.half * side
                            strip(c, x + ox, y + oy, x + ox + ux * 3f, y + oy + uy * 3f, 0.13f, 0f, p.white)
                        }
                        d += 9f
                    }
                }
                run += len
            }
        }

        // The way to go, laid on the road from the car onward
        val step = nav?.route?.steps?.getOrNull(nav.stepIndex)
        val guided = route != null && nav != null && nav.route === route && step != null && !nav.arrived
        val done = if (guided) (step!!.at - nav!!.toNextM - 4).coerceAtLeast(0.0) else 0.0
        if (route != null) for (pass in 0..1) for (i in 1 until route.lats.size) {
            if (route.along[i] <= done) continue
            var ax = s.x(route.lons[i - 1]); var ay = s.y(route.lats[i - 1])
            val bx = s.x(route.lons[i]); val by = s.y(route.lats[i])
            val span = route.along[i] - route.along[i - 1]
            if (span > 0 && route.along[i - 1] < done) {
                val t = ((done - route.along[i - 1]) / span).toFloat()
                ax += (bx - ax) * t; ay += (by - ay) * t
            }
            if (!near((ax + bx) / 2, (ay + by) / 2, hypot(bx - ax, by - ay) / 2)) continue
            if (pass == 0) strip(c, ax, ay, bx, by, 2.4f, 0.8f, fade(accent, 0x45))
            else {
                val mid = (route.along[i - 1] + route.along[i]) / 2
                val jam = route.jams.firstOrNull { mid >= it.from && mid <= it.to }
                val color = if (jam == null) mix(accent, -1, 0.08f) else if (route.red(jam)) 0xFFFF3B30.toInt() else 0xFFFFC400.toInt()
                strip(c, ax, ay, bx, by, 1.2f, 0.4f, color)
            }
        }

        // Buildings, farthest first. Any between the camera and the car are seen through.
        val standing = ArrayList<Pair<Float, Block>>()
        for (b in s.blocks) if (near(b.cx, b.cy, b.radius)) standing.add(hypot(b.cx - camX, b.cy - camY) - b.radius to b)
        standing.sortByDescending { it.first }
        standing.forEach { (_, b) ->
            val inWay = forward(b.cx, b.cy) - b.radius < back + 10f && abs(right(b.cx, b.cy)) - b.radius < 14f
            block(c, b, p, night, inWay)
        }

        // Lights and stop signs ahead: one per junction, drawn over the buildings so none is hidden
        val ahead = ArrayList<Pair<Float, RoadSign>>()
        for (sign in signs) {
            if (sign.kind != "light" && sign.kind != "stop") continue
            val x = s.x(sign.lon); val y = s.y(sign.lat)
            val f = forward(x, y) - back
            if (f < 6f || f > 320f || abs(right(x, y)) > 28f) continue
            ahead.add(f to sign)
        }
        ahead.sortBy { it.first }
        val junctions = ArrayList<Pair<Float, RoadSign>>()
        for (a in ahead) if (junctions.none { it.second.kind == a.second.kind && a.first - it.first < 35f }) junctions.add(a)
        val shown = junctions.take(5)
        for (i in shown.indices.reversed()) {
            val (f, sign) = shown[i]
            val x = s.x(sign.lon) + cosH * 7f; val y = s.y(sign.lat) - sinH * 7f
            val tag = if (i == 0) (if (sign.kind == "stop") "Stop · " else "Light · ") + NavRepo.distanceText(f.toDouble(), settings) else null
            marker(c, x, y, sign.kind == "stop", tag, night)
        }

        // Where to turn
        var turnIn: Double? = null
        var turnWord = ""
        if (guided) {
            turnWord = when (step!!.turn) {
                Turn.LEFT -> "Turn left"; Turn.RIGHT -> "Turn right"
                Turn.SLIGHT_LEFT -> "Keep left"; Turn.SLIGHT_RIGHT -> "Keep right"
                Turn.UTURN -> "U-turn"; Turn.ROUNDABOUT -> "Roundabout"; Turn.ARRIVE -> "Arrive"
                Turn.STRAIGHT -> ""
            }
            if (turnWord.isNotEmpty()) {
                turnIn = nav!!.toNextM
                val i = route!!.along.indexOfFirst { it >= step.at }
                if (i >= 0) {
                    val x = s.x(route.lons[i]); val y = s.y(route.lats[i])
                    if (near(x, y, 10f) && seen(x, y, 0f)) pin(c, x, y, turnWord, accent)
                }
            }
        }

        car(c, carX, carY, settings.markerColor.toInt(), accent)
        coming(c, shown, turnIn, turnWord, accent, settings)
    }

    private fun block(c: android.graphics.Canvas, b: Block, p: Palette, night: Boolean, seeThrough: Boolean) {
        val points = b.xy.size / 2
        // Tall towers are pressed down so they don't hide the road
        val tall = if (b.height <= 10f) b.height else (10f + (b.height - 10f) * 0.3f).coerceAtMost(40f)
        val alpha = if (seeThrough) 0x30 else 0xFF
        val fog = ((forward(b.cx, b.cy) - 130f) / (FAR - 130f)).coerceIn(0f, 0.85f)
        val tone = floatArrayOf(1f, 0.9f, 0.82f, 0.95f)[(abs((b.cx * 7 + b.cy * 13).toInt())) % 4]
        // The far walls of a building go down before its near ones
        val order = (0 until points - 1).sortedByDescending { i ->
            hypot((b.xy[i * 2] + b.xy[i * 2 + 2]) / 2 - camX, (b.xy[i * 2 + 1] + b.xy[i * 2 + 3]) / 2 - camY)
        }
        for (i in order) {
            val ax = b.xy[i * 2]; val ay = b.xy[i * 2 + 1]; val bx = b.xy[i * 2 + 2]; val by = b.xy[i * 2 + 3]
            val len = hypot(bx - ax, by - ay)
            if (len < 0.3f) continue
            val facing = abs((bx - ax) / len * sinH + (by - ay) / len * cosH)
            val wall = mix(shade(p.wall, (0.62f + 0.34f * facing) * tone), p.skyLow, fog)
            begin(); add(ax, ay, 0f); add(bx, by, 0f); add(bx, by, tall); add(ax, ay, tall)
            fillShape(c, fade(wall, alpha))
            if (seeThrough || (forward(ax, ay) + forward(bx, by)) / 2 > 190f) continue
            // Rows of windows give the height and the sense of passing by
            val glass = mix(mix(wall, p.glass, if (night) 0.45f else 0.6f), p.skyLow, fog)
            var z = 2.4f
            var floors = 0
            while (z + 1.3f < tall && floors < 10) {
                begin(); add(ax, ay, z); add(bx, by, z); add(bx, by, z + 1.2f); add(ax, ay, z + 1.2f)
                fillShape(c, glass)
                z += 3.2f; floors++
            }
            var d = 3.5f
            stroke.color = wall
            while (d < len && floors > 0) {
                val x = ax + (bx - ax) * d / len; val y = ay + (by - ay) * d / len
                val deep = depth(forward(x, y), 0f)
                if (deep > NEAR && deep < 170f) {
                    stroke.strokeWidth = (focal * 0.6f / deep).coerceAtMost(30f)
                    edge(c, x, y, 2.4f, z - 2f)
                }
                d += 3.5f
            }
        }
        // The roof, with a bright rim
        val roof = mix(mix(shade(p.wall, tone), -1, if (night) 0.07f else 0.3f), p.skyLow, fog)
        begin()
        val skip = 1 + points / MAX
        for (i in 0 until points step skip) add(b.xy[i * 2], b.xy[i * 2 + 1], tall)
        fillShape(c, fade(roof, alpha))
        stroke.color = fade(mix(roof, -1, if (night) 0.16f else 0.5f), if (seeThrough) 0x60 else 0xFF)
        stroke.strokeWidth = 1.2f * dp
        for (i in 0 until points - 1) edge(c, b.xy[i * 2], b.xy[i * 2 + 1], b.xy[i * 2 + 2], b.xy[i * 2 + 3], tall)
    }

    private fun pill(c: android.graphics.Canvas, x: Float, y: Float, words: String, color: Int) {
        text.textSize = 14f * dp; text.textAlign = Paint.Align.LEFT
        val wide = text.measureText(words) + 22f * dp
        fill.color = color
        c.drawRoundRect(x, y - 14f * dp, x + wide, y + 14f * dp, 14f * dp, 14f * dp, fill)
        text.color = -1
        c.drawText(words, x + 11f * dp, y + 5f * dp, text)
    }

    /** A traffic light or stop sign on a tall post, never too small to make out. */
    private fun marker(c: android.graphics.Canvas, x: Float, y: Float, stop: Boolean, tag: String?, night: Boolean) {
        if (!seen(x, y, 8f)) return
        val u = (focal * 1.3f / depth(forward(x, y), 8f)).coerceIn(9f * dp, 17f * dp)
        val gx = sx(x, y, 0f); val gy = sy(x, y, 0f); val tx = sx(x, y, 8f); val ty = sy(x, y, 8f)
        stroke.color = if (night) 0xFFC8D0DC.toInt() else 0xFF2E333B.toInt(); stroke.strokeWidth = 2.5f * dp
        c.drawLine(gx, gy, tx, ty, stroke)
        fill.color = stroke.color
        c.drawCircle(gx, gy, 3.5f * dp, fill)
        if (stop) {
            val r = u * 1.3f
            val mid = ty - r * 0.6f
            path.rewind()
            for (i in 0 until 8) {
                val a = Math.toRadians(22.5 + 45.0 * i)
                val px = tx + r * cos(a).toFloat(); val py = mid + r * sin(a).toFloat()
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
            fill.color = 0xFFD8352A.toInt(); c.drawPath(path, fill)
            stroke.color = -1; stroke.strokeWidth = 2f * dp; c.drawPath(path, stroke)
            text.textSize = r * 0.62f; text.textAlign = Paint.Align.CENTER; text.color = -1
            c.drawText("STOP", tx, mid + r * 0.22f, text)
        } else {
            // All three lamps lit as a symbol: the live colour isn't known
            val half = u * 0.75f; val top = ty - u * 3f; val foot = ty + u * 0.3f
            fill.color = 0xFF101318.toInt()
            c.drawRoundRect(tx - half, top, tx + half, foot, u * 0.45f, u * 0.45f, fill)
            stroke.color = 0xD9FFFFFF.toInt(); stroke.strokeWidth = 1.5f * dp
            c.drawRoundRect(tx - half, top, tx + half, foot, u * 0.45f, u * 0.45f, stroke)
            fill.color = 0xFFFF4D43.toInt(); c.drawCircle(tx, ty - u * 2.3f, u * 0.4f, fill)
            fill.color = 0xFFFFC14D.toInt(); c.drawCircle(tx, ty - u * 1.35f, u * 0.4f, fill)
            fill.color = 0xFF3DDC84.toInt(); c.drawCircle(tx, ty - u * 0.4f, u * 0.4f, fill)
        }
        if (tag != null) pill(c, tx + u * 1.8f, ty - u, tag, 0xEE0A0D13.toInt())
    }

    /** The corner to turn at. */
    private fun pin(c: android.graphics.Canvas, x: Float, y: Float, words: String, accent: Int) {
        val gx = sx(x, y, 0f); val gy = sy(x, y, 0f)
        val top = (gy - 132f * dp).coerceAtLeast(70f * dp)
        stroke.color = accent; stroke.strokeWidth = 3f * dp
        c.drawLine(gx, gy, gx, top, stroke)
        fill.color = -1; c.drawCircle(gx, gy, 7f * dp, fill)
        fill.color = accent; c.drawCircle(gx, gy, 4.5f * dp, fill)
        text.textSize = 14f * dp
        pill(c, gx - (text.measureText(words) + 22f * dp) / 2, top, words, mix(accent, 0xFF000000.toInt(), 0.15f))
    }

    /** The driver's car, in the color picked for the map marker. */
    private fun car(c: android.graphics.Canvas, x: Float, y: Float, paint: Int, accent: Int) {
        val k = CAR_SIZE
        // Corners are given as across, along and up from the middle of the car
        fun put(a: Float, l: Float, z: Float) = add(x + (a * cosH + l * sinH) * k, y + (-a * sinH + l * cosH) * k, z * k)
        fun quad(color: Int, vararg v: Float) {
            begin()
            var i = 0
            while (i + 2 < v.size) { put(v[i], v[i + 1], v[i + 2]); i += 3 }
            fillShape(c, color)
        }
        val body = fade(paint, 0xFF)
        // Glow and shadow on the road
        val rings = listOf(2.4f to fade(accent, 0x12), 2.1f to fade(accent, 0x14), 1.8f to fade(accent, 0x18), 1.5f to fade(accent, 0x1C), 1.2f to 0x90000000.toInt())
        for ((size, color) in rings) {
            begin()
            for (i in 0 until 40) {
                val a = i * Math.PI / 20
                put((cos(a) * size).toFloat(), (sin(a) * size * 1.9).toFloat(), 0f)
            }
            fillShape(c, color)
        }
        // Wheels
        for (a in floatArrayOf(-0.98f, 0.98f)) for (l in floatArrayOf(-1.45f, 1.45f))
            quad(0xFF0B0D10.toInt(), a, l - 0.42f, 0f, a, l + 0.42f, 0f, a, l + 0.42f, 0.7f, a, l - 0.42f, 0.7f)
        // Lower body: sides, back, top
        for (a in floatArrayOf(-1f, 1f))
            quad(shade(body, 0.66f), a, -2.25f, 0.35f, a, 2.25f, 0.35f, a * 0.94f, 2.1f, 1.0f, a * 0.96f, -2.2f, 1.05f)
        quad(shade(body, 0.8f), -1f, -2.25f, 0.35f, 1f, -2.25f, 0.35f, 0.96f, -2.2f, 1.05f, -0.96f, -2.2f, 1.05f)
        quad(body, -0.96f, -2.2f, 1.05f, 0.96f, -2.2f, 1.05f, 0.94f, 2.1f, 1.0f, -0.94f, 2.1f, 1.0f)
        // Glass house and roof
        val glass = 0xFF1C2836.toInt()
        for (a in floatArrayOf(-1f, 1f))
            quad(shade(glass, 0.8f), a * 0.9f, -1.5f, 1.05f, a * 0.9f, 1.0f, 1.02f, a * 0.7f, 0.25f, 1.68f, a * 0.72f, -0.95f, 1.7f)
        quad(glass, -0.9f, 1.0f, 1.02f, 0.9f, 1.0f, 1.02f, 0.7f, 0.25f, 1.68f, -0.7f, 0.25f, 1.68f)
        quad(mix(glass, -1, 0.14f), -0.9f, -1.5f, 1.05f, 0.9f, -1.5f, 1.05f, 0.72f, -0.95f, 1.7f, -0.72f, -0.95f, 1.7f)
        quad(mix(body, -1, 0.18f), -0.72f, -0.95f, 1.7f, 0.72f, -0.95f, 1.7f, 0.7f, 0.25f, 1.68f, -0.7f, 0.25f, 1.68f)
        // Bumper, number plate, mirrors and a shine along the roof
        quad(0xFF15181E.toInt(), -0.98f, -2.29f, 0.35f, 0.98f, -2.29f, 0.35f, 0.98f, -2.28f, 0.62f, -0.98f, -2.28f, 0.62f)
        quad(0xFFE9EDF3.toInt(), -0.28f, -2.3f, 0.66f, 0.28f, -2.3f, 0.66f, 0.28f, -2.29f, 0.88f, -0.28f, -2.29f, 0.88f)
        for (a in floatArrayOf(-1f, 1f))
            quad(shade(body, 0.75f), a * 0.95f, 0.75f, 1.02f, a * 1.3f, 0.75f, 1.02f, a * 1.3f, 0.7f, 1.3f, a * 0.95f, 0.7f, 1.3f)
        quad(mix(body, -1, 0.45f), -0.5f, -0.9f, 1.71f, -0.36f, -0.9f, 1.71f, -0.34f, 0.2f, 1.69f, -0.48f, 0.2f, 1.69f)
        // Tail lights
        for (a in floatArrayOf(-0.68f, 0.68f))
            quad(0xFFFF3B30.toInt(), a - 0.24f, -2.27f, 0.72f, a + 0.24f, -2.27f, 0.72f, a + 0.24f, -2.25f, 0.92f, a - 0.24f, -2.25f, 0.92f)
    }

    /** What is coming up, in order, along the foot of the screen. */
    private fun coming(c: android.graphics.Canvas, signs: List<Pair<Float, RoadSign>>, turnIn: Double?, turn: String, accent: Int, settings: AppSettings) {
        val items = ArrayList<Triple<Double, String, Int>>()
        for ((f, sign) in signs) {
            val stop = sign.kind == "stop"
            items.add(Triple(f.toDouble(), if (stop) "Stop" else "Light", if (stop) 0xFFFF4D43.toInt() else 0xFFFFC14D.toInt()))
        }
        if (turnIn != null) items.add(Triple(turnIn, turn, accent))
        if (items.isEmpty()) return
        items.sortBy { it.first }
        val words = items.take(3).map { it.second + "  " + NavRepo.distanceText(it.first, settings) to it.third }
        text.textSize = 14f * dp; text.textAlign = Paint.Align.LEFT
        val gap = 24f * dp
        var wide = gap * (words.size - 1) + 32f * dp
        for (word in words) wide += text.measureText(word.first) + 16f * dp
        var x = (w - wide) / 2
        val y = h - 112f * dp
        fill.color = 0xEB0A0D13.toInt()
        c.drawRoundRect(x, y - 19f * dp, x + wide, y + 19f * dp, 19f * dp, 19f * dp, fill)
        x += 16f * dp
        words.forEachIndexed { i, (label, color) ->
            fill.color = color; c.drawCircle(x + 5f * dp, y, 5f * dp, fill)
            text.color = if (i == 0) -1 else 0xFFAAB4C4.toInt()
            c.drawText(label, x + 16f * dp, y + 5f * dp, text)
            x += text.measureText(label) + 16f * dp + gap
        }
    }

    private companion object { const val MAX = 96 }
}
