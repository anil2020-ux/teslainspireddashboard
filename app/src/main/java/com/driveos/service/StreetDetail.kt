package com.driveos.service

import com.driveos.data.Fix
import org.json.JSONObject
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Geometry
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import java.net.URLEncoder
import kotlin.math.cos
import kotlin.math.hypot

/** Optional close-up annotations. Kept separate from speed limits and the routable road graph. */
internal object StreetDetail {
    fun distance(a: Fix, b: Fix) = hypot(
        (a.lat - b.lat) * 110540, (a.lon - b.lon) * 111320 * cos(Math.toRadians(a.lat))
    )

    fun load(f: Fix): FeatureCollection {
        val near = "(around:550,${f.lat},${f.lon})"
        val q = """
            [out:json][timeout:8];(
              way$near["footway"="crossing"]["crossing"!~"^(unmarked|no)$"]["crossing:markings"!="no"];
              way$near["area:highway"~"^(traffic_island|median)$"];
              way$near["highway"][~"^turn:lanes(:forward|:backward)?$"~"."];
              node$near["amenity"="parking_entrance"];
              way(around:250,${f.lat},${f.lon})["amenity"="parking_space"];
            );out geom 800;
        """.trimIndent()
        return parse(JSONObject(NavRepo.get("https://overpass-api.de/api/interpreter?data=" +
            URLEncoder.encode(q, "UTF-8"), 10000)))
    }

    fun parse(response: JSONObject): FeatureCollection {
        val features = mutableListOf<Feature>()
        fun add(kind: String, shape: Geometry) {
            features += Feature.fromGeometry(shape).apply { addStringProperty("kind", kind) }
        }
        val items = response.getJSONArray("elements")
        for (i in 0 until items.length()) {
            val item = items.getJSONObject(i)
            val tags = item.optJSONObject("tags") ?: continue
            if (tags.optString("amenity") == "parking_entrance") {
                add("entrance", Point.fromLngLat(item.getDouble("lon"), item.getDouble("lat")))
                continue
            }
            val geometry = item.optJSONArray("geometry") ?: continue
            val points = (0 until geometry.length()).map { j ->
                val p = geometry.getJSONObject(j)
                Point.fromLngLat(p.getDouble("lon"), p.getDouble("lat"))
            }
            if (points.size < 2) continue
            when {
                tags.optString("footway") == "crossing" -> add("crossing", LineString.fromLngLats(points))
                tags.optString("amenity") == "parking_space" -> add("bay", LineString.fromLngLats(points))
                tags.has("area:highway") && points.size >= 4 && points.first() == points.last() ->
                    add("island", Polygon.fromLngLats(listOf(points)))
                else -> {
                    val forward = tags.optString("turn:lanes:forward").ifBlank {
                        if (tags.optString("oneway") in listOf("yes", "1", "true")) tags.optString("turn:lanes") else ""
                    }
                    val backward = tags.optString("turn:lanes:backward")
                    // Skip ambiguous lane layouts. Only paint mapped directions.
                    arrows(points, forward).forEach { add("lane", it) }
                    arrows(points.asReversed(), backward).forEach { add("lane", it) }
                }
            }
        }
        return FeatureCollection.fromFeatures(features)
    }

    // Vector tiles have schematic widths. Center a compact group on each approach
    // instead of projecting real-world lane widths beyond the edges of the drawn road.
    private fun arrows(way: List<Point>, turns: String): List<LineString> {
        if (turns.isBlank()) return emptyList()
        val lanes = turns.split('|')
        if (lanes.size > 6) return emptyList()
        val scale = 111320 * cos(Math.toRadians(way.last().latitude()))
        val lines = mutableListOf<LineString>()
        var back = 21.0
        for (i in way.lastIndex downTo 1) {
            val end = way[i]
            val dx = (end.longitude() - way[i-1].longitude()) * scale
            val dy = (end.latitude() - way[i-1].latitude()) * 110540
            val length = hypot(dx, dy)
            if (length < 0.1) continue
            if (length < back) { back -= length; continue }
            val east = dx / length
            val north = dy / length
            lanes.forEachIndexed { index, lane ->
                val spacing = minOf(1.92, 6.0 / lanes.size)
                val offset = (index + 0.5 - lanes.size / 2.0) * spacing
                fun point(side: Double, ahead: Double) = Point.fromLngLat(
                    end.longitude() + ((offset + side * spacing / 3.1) * north + (ahead * 0.82 - back) * east) / scale,
                    end.latitude() + ((ahead * 0.82 - back) * north - (offset + side * spacing / 3.1) * east) / 110540,
                )
                fun stroke(vararg p: Point) { lines += LineString.fromLngLats(p.toList()) }
                for (turn in lane.split(';')) {
                    if (turn == "through") {
                        stroke(point(0.0, -2.4), point(0.0, 2.4))
                        stroke(point(-0.72, 1.3), point(0.0, 2.4), point(0.72, 1.3))
                    } else if (turn == "left" || turn == "right") {
                        val side = if (turn == "left") -1.0 else 1.0
                        stroke(point(0.0, -2.4), point(0.0, 0.5), point(1.22 * side, 0.5))
                        stroke(point(0.5 * side, 1.2), point(1.22 * side, 0.5), point(0.5 * side, -0.2))
                    }
                }
            }
            break
        }
        return lines
    }
}
