package com.driveos.ui

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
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
import com.driveos.data.DriveState
import com.driveos.data.RoadSign
import com.driveos.service.RoadSnap
import com.driveos.service.Route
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
 * The road as the driver sees it: a camera at eye height looking straight ahead, drawn from the
 * same buildings and roads the map has loaded. The map engine can't tilt past 60 degrees, so it
 * can't show a horizon; this draws the perspective itself.
 */

private const val EYE = 2.4f          // metres above the road
private const val NEAR = 1.2f         // nothing closer than this is drawn
private const val FAR = 380f
private const val SKYLINE = 0.40f     // horizon, as a share of the screen height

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
    0xFF02040A.toInt(), 0xFF182338.toInt(), 0xFF07090D.toInt(), 0xFF1B1F27.toInt(), 0xFF4A5262.toInt(),
    0xFF2A3140.toInt(), 0xFFE8C77A.toInt(), 0xFFB9C0CC.toInt(), 0xFFB8902F.toInt(),
)

/** [heading] is the way the car points. [onReady] says whether there is enough to draw, so the map can stay otherwise. */
@Composable
internal fun DriverView(map: MapLibreMap, night: Boolean, route: Route?, heading: () -> Float, accent: androidx.compose.ui.graphics.Color, onReady: (Boolean) -> Unit) {
    var scene by remember { mutableStateOf<Scene?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val cam = remember { floatArrayOf(Float.NaN, Float.NaN, 0f) }   // x, y, heading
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
        drawIntoCanvas { pen.draw(it.nativeCanvas, size.width, size.height, s, cam, colors, night, line, DriveState.roadSigns.value, accent.toArgb()) }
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

/** Whether the camera stands inside this footprint, as in a parking garage. */
private fun inside(b: Block, x: Float, y: Float): Boolean {
    var hit = false
    var j = b.xy.size / 2 - 1
    for (i in 0 until b.xy.size / 2) {
        val ax = b.xy[i * 2]; val ay = b.xy[i * 2 + 1]; val bx = b.xy[j * 2]; val by = b.xy[j * 2 + 1]
        if ((ay > y) != (by > y) && x < (bx - ax) * (y - ay) / (by - ay) + ax) hit = !hit
        j = i
    }
    return hit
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
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    private val inX = FloatArray(16); private val inF = FloatArray(16); private val inZ = FloatArray(16)
    private val outX = FloatArray(32); private val outF = FloatArray(32); private val outZ = FloatArray(32)
    private var n = 0

    private var w = 0f; private var h = 0f; private var focal = 0f; private var horizon = 0f
    private var camX = 0f; private var camY = 0f; private var sinH = 0f; private var cosH = 1f

    private fun right(x: Float, y: Float) = (x - camX) * cosH - (y - camY) * sinH
    private fun forward(x: Float, y: Float) = (x - camX) * sinH + (y - camY) * cosH
    private fun sx(r: Float, f: Float) = w / 2 + focal * r / f
    private fun sy(z: Float, f: Float) = horizon + focal * (EYE - z) / f

    private fun begin() { n = 0 }
    private fun add(x: Float, y: Float, z: Float) { inX[n] = right(x, y); inF[n] = forward(x, y); inZ[n] = z; n++ }

    /** Cuts off the part behind the camera, then fills what is left. */
    private fun fillShape(c: android.graphics.Canvas, color: Int) {
        var m = 0
        for (i in 0 until n) {
            val j = (i + 1) % n
            val a = inF[i] >= NEAR; val b = inF[j] >= NEAR
            if (a) { outX[m] = inX[i]; outF[m] = inF[i]; outZ[m] = inZ[i]; m++ }
            if (a != b) {
                val t = (NEAR - inF[i]) / (inF[j] - inF[i])
                outX[m] = inX[i] + (inX[j] - inX[i]) * t; outF[m] = NEAR; outZ[m] = inZ[i] + (inZ[j] - inZ[i]) * t; m++
            }
        }
        if (m < 3) return
        path.rewind()
        for (i in 0 until m) {
            val x = sx(outX[i], outF[i]); val y = sy(outZ[i], outF[i])
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        fill.color = color
        c.drawPath(path, fill)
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

    private fun near(x: Float, y: Float, reach: Float): Boolean {
        val f = forward(x, y)
        return f > -reach && f < FAR + reach && abs(right(x, y)) < f.coerceAtLeast(0f) * 1.6f + reach + 20f
    }

    fun draw(c: android.graphics.Canvas, width: Float, height: Float, s: Scene, cam: FloatArray, p: Palette, night: Boolean,
             route: Route?, signs: List<RoadSign>, accent: Int) {
        w = width; h = height; horizon = h * SKYLINE
        focal = (w / 2) / tan(Math.toRadians(39.0)).toFloat()
        camX = cam[0]; camY = cam[1]
        val rad = Math.toRadians(cam[2].toDouble()); sinH = sin(rad).toFloat(); cosH = cos(rad).toFloat()

        fill.color = -1   // a shader takes its see-through from the last color used
        fill.shader = LinearGradient(0f, 0f, 0f, horizon, p.skyTop, p.skyLow, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, horizon, fill)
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
                if (pass == 0) strip(c, ax, ay, bx, by, r.half + 0.5f, r.half * 0.5f, p.kerb)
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
                    if (!r.oneway) strip(c, ax, ay, bx, by, 0.12f, 0f, p.yellow)
                    var d = 9f - run % 9f
                    while (d < len) {
                        val x = ax + ux * d; val y = ay + uy * d
                        val f = forward(x, y)
                        if (f > 0f && f < 110f) for (side in floatArrayOf(-0.5f, 0.5f)) {
                            val ox = -uy * r.half * side; val oy = ux * r.half * side
                            strip(c, x + ox, y + oy, x + ox + ux * 3f, y + oy + uy * 3f, 0.09f, 0f, p.white)
                        }
                        d += 9f
                    }
                }
                run += len
            }
        }

        // The way to go, laid on the road
        if (route != null) {
            val ribbon = (accent and 0x00FFFFFF) or (0xD0 shl 24)
            for (i in 1 until route.lats.size) {
                val ax = s.x(route.lons[i - 1]); val ay = s.y(route.lats[i - 1])
                val bx = s.x(route.lons[i]); val by = s.y(route.lats[i])
                if (near((ax + bx) / 2, (ay + by) / 2, hypot(bx - ax, by - ay) / 2)) strip(c, ax, ay, bx, by, 1.1f, 0f, ribbon)
            }
        }

        // Everything that stands up, farthest first
        val standing = ArrayList<Pair<Float, () -> Unit>>()
        for (b in s.blocks) {
            if (!near(b.cx, b.cy, b.radius) || inside(b, camX, camY)) continue
            val d = hypot(b.cx - camX, b.cy - camY) - b.radius
            standing.add(d to { block(c, b, p, night) })
        }
        for (sign in signs) {
            if (sign.kind != "traffic_signals" && sign.kind != "stop") continue
            val x = s.x(sign.lon); val y = s.y(sign.lat)
            val f = forward(x, y)
            if (f < 5f || f > 220f || abs(right(x, y)) > 30f) continue
            standing.add(f to { post(c, right(x, y) + 6.5f, f, sign.kind == "stop") })
        }
        standing.sortByDescending { it.first }
        standing.forEach { it.second() }

        hood(c, accent)
    }

    private fun block(c: android.graphics.Canvas, b: Block, p: Palette, night: Boolean) {
        val points = b.xy.size / 2
        // The far walls of a building go down before its near ones
        val order = (0 until points - 1).sortedByDescending { i ->
            hypot((b.xy[i * 2] + b.xy[i * 2 + 2]) / 2 - camX, (b.xy[i * 2 + 1] + b.xy[i * 2 + 3]) / 2 - camY)
        }
        for (i in order) {
            val ax = b.xy[i * 2]; val ay = b.xy[i * 2 + 1]; val bx = b.xy[i * 2 + 2]; val by = b.xy[i * 2 + 3]
            val fa = forward(ax, ay); val fb = forward(bx, by)
            if (fa < NEAR && fb < NEAR) continue
            val len = hypot(bx - ax, by - ay)
            if (len < 0.3f) continue
            val facing = abs((bx - ax) / len * sinH + (by - ay) / len * cosH)
            val fog = (((fa + fb) / 2 - 90f) / (FAR - 90f)).coerceIn(0f, 0.85f)
            val tone = floatArrayOf(1f, 0.9f, 0.82f, 0.95f)[(abs((b.cx * 7 + b.cy * 13).toInt())) % 4]
            val wall = mix(shade(p.wall, (0.68f + 0.32f * facing) * tone), p.skyLow, fog)
            begin(); add(ax, ay, 0f); add(bx, by, 0f); add(bx, by, b.height); add(ax, ay, b.height)
            fillShape(c, wall)
            stroke.color = mix(shade(wall, 0.6f), p.skyLow, fog); stroke.strokeWidth = 2f
            if (fa > NEAR) { val x = sx(right(ax, ay), fa); c.drawLine(x, sy(0f, fa), x, sy(b.height, fa), stroke) }
            if (fa > NEAR && fb > NEAR) c.drawLine(sx(right(ax, ay), fa), sy(b.height, fa), sx(right(bx, by), fb), sy(b.height, fb), stroke)
            if ((fa + fb) / 2 > 170f) continue
            // Rows of windows give the height and the sense of passing by
            val glass = mix(mix(wall, p.glass, if (night) 0.45f else 0.6f), p.skyLow, fog)
            var z = 2.6f
            var floors = 0
            while (z + 1.4f < b.height && floors < 24) {
                begin(); add(ax, ay, z); add(bx, by, z); add(bx, by, z + 1.3f); add(ax, ay, z + 1.3f)
                fillShape(c, glass)
                z += 3.4f; floors++
            }
            // Upright breaks between the windows
            var d = 3.5f
            while (d < len && floors > 0) {
                val x = ax + (bx - ax) * d / len; val y = ay + (by - ay) * d / len
                val f = forward(x, y)
                if (f > NEAR && f < 90f) {
                    stroke.color = wall
                    stroke.strokeWidth = (focal * 0.45f / f).coerceAtMost(40f)
                    val px = sx(right(x, y), f)
                    c.drawLine(px, sy(2.6f, f), px, sy(z - 2.1f, f), stroke)
                }
                d += 3.5f
            }
        }
    }

    private fun post(c: android.graphics.Canvas, r: Float, f: Float, stop: Boolean) {
        val x = sx(r, f); val unit = focal / f
        stroke.color = 0xFF3A3F48.toInt(); stroke.strokeWidth = (0.18f * unit).coerceAtLeast(1.5f)
        c.drawLine(x, sy(0f, f), x, sy(if (stop) 2.2f else 4.6f, f), stroke)
        if (stop) {
            fill.color = 0xFFD8352A.toInt()
            c.drawCircle(x, sy(2.6f, f), 0.55f * unit, fill)
            fill.color = -1
            c.drawRect(x - 0.34f * unit, sy(2.68f, f), x + 0.34f * unit, sy(2.52f, f), fill)
        } else {
            fill.color = 0xFF14171C.toInt()
            c.drawRoundRect(x - 0.42f * unit, sy(6.6f, f), x + 0.42f * unit, sy(4.4f, f), 0.15f * unit, 0.15f * unit, fill)
            listOf(0xFFFF4D43.toInt() to 6.2f, 0xFFFFC14D.toInt() to 5.5f, 0xFF3DDC84.toInt() to 4.8f).forEach { (color, z) ->
                fill.color = color
                c.drawCircle(x, sy(z, f), 0.24f * unit, fill)
            }
        }
    }

    /** The nose of the car, so it reads as sitting inside it. */
    private fun hood(c: android.graphics.Canvas, accent: Int) {
        path.rewind()
        path.moveTo(w * 0.18f, h)
        path.quadTo(w * 0.28f, h * 0.87f, w * 0.5f, h * 0.855f)
        path.quadTo(w * 0.72f, h * 0.87f, w * 0.82f, h)
        path.close()
        fill.color = 0xF20B0E13.toInt()
        c.drawPath(path, fill)
        stroke.color = (accent and 0x00FFFFFF) or (0x66 shl 24); stroke.strokeWidth = h * 0.004f
        c.drawPath(path, stroke)
    }
}
