package com.driveos.service

import com.driveos.data.Fix
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.*

enum class StopKind(val label: String, val amenities: String) {
    GAS("Gas", "fuel"), FOOD("Food", "restaurant|fast_food"), COFFEE("Coffee", "cafe"),
    PARKING("Parking", "parking")
}

data class StopChoice(val place: Place, val meters: Double, val extraMinutes: Int = 0)

object RoutePlaces {
    private fun distance(a: Double, b: Double, c: Double, d: Double) =
        hypot((a - c) * 110540, (b - d) * 111320 * cos(Math.toRadians(a)))

    // Sample by distance, including long straight segments with very few geometry points.
    private fun corridor(r: Route, from: Double): List<Pair<Double, Double>> {
        val end = min(r.meters, from + 12000)
        return (0..ceil((end - from) / 400).toInt()).map { index ->
            val at = min(end, from + index * 400)
            val i = r.along.binarySearch(at).let { if (it < 0) -it - 1 else it }.coerceIn(1, r.along.lastIndex)
            val part = (at - r.along[i - 1]) / (r.along[i] - r.along[i - 1]).coerceAtLeast(0.001)
            fun interpolate(v: DoubleArray) = v[i - 1] + part * (v[i] - v[i - 1])
            interpolate(r.lats) to interpolate(r.lons)
        }
    }

    fun find(n: NavState, fix: Fix, kind: StopKind): List<StopChoice> {
        val dest = n.dest
        val parking = kind == StopKind.PARKING
        val route = n.route ?: return emptyList()
        val points = if (parking) listOf(dest.lat to dest.lon) else corridor(route, route.meters - n.remainM)
        val path = points.joinToString(",") { "${it.first},${it.second}" }
        val radius = if (parking) 650 else 500
        val excluded = if (parking) "private|no|customers" else "private|no"
        val q = """[out:json][timeout:12];nwr["amenity"~"^(${kind.amenities})$"]["access"!~"^($excluded)$"](around:$radius,$path);out center 250;"""
        val data = NavRepo.get("https://overpass-api.de/api/interpreter?data=" + URLEncoder.encode(q, "UTF-8"))
        val items = JSONObject(data).getJSONArray("elements")
        val choices = (0 until items.length()).mapNotNull { i ->
            val item = items.getJSONObject(i)
            val pos = item.optJSONObject("center") ?: item
            val tags = item.optJSONObject("tags") ?: return@mapNotNull null
            val lat = pos.optDouble("lat")
            val lon = pos.optDouble("lon")
            if (!lat.isFinite() || !lon.isFinite()) return@mapNotNull null
            val name = tags.optString("name").ifBlank { tags.optString("brand") }.ifBlank {
                if (parking) "Parking" else tags.optString("amenity").replace('_', ' ')
            }
            val detail = listOf(tags.optString("addr:street"), if (tags.optString("fee") == "yes") "Paid" else "")
                .filter { it.isNotBlank() }.joinToString(" · ")
            val meters = if (parking) distance(dest.lat, dest.lon, lat, lon) else distance(fix.lat, fix.lon, lat, lon)
            if (parking && meters > radius) return@mapNotNull null
            StopChoice(Place(name, detail, lat, lon), meters)
        }.sortedBy { it.meters }.distinctBy { Triple(it.place.name, (it.place.lat * 1000).roundToInt(), (it.place.lon * 1000).roundToInt()) }
        if (parking || choices.isEmpty()) return choices.take(2)

        // One directed travel-time matrix. Compare against the same provider's direct drive
        // so a traffic-adjusted ETA or a partially completed route can't distort the delta.
        val candidates = choices.take(8)
        val coords = listOf("${fix.lon},${fix.lat}") + candidates.map { "${it.place.lon},${it.place.lat}" } + "${dest.lon},${dest.lat}"
        val base = "https://routing.openstreetmap.de/routed-car/table/v1/driving/" + coords.joinToString(";")
        val body = if (n.allowTolls) NavRepo.get(base) else runCatching { NavRepo.get("$base?exclude=toll") }
            .getOrElse { NavRepo.get(base) }
        val times = JSONObject(body).getJSONArray("durations")
        val direct = times.getJSONArray(0).getDouble(coords.lastIndex)
        return candidates.mapIndexedNotNull { i, option ->
            val via = times.getJSONArray(0).optDouble(i + 1) + times.getJSONArray(i + 1).optDouble(coords.lastIndex)
            if (!via.isFinite()) null else option.copy(extraMinutes = ((via - direct) / 60).roundToInt().coerceAtLeast(0))
        }.sortedBy { it.extraMinutes }.take(3)
    }
}
