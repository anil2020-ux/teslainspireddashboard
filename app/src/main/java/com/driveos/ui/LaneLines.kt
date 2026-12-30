package com.driveos.ui

import com.driveos.service.SpeedLimitRepo
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val LANE_M = 3.5

/**
 * Meters on the ground to screen units. True to scale from zoom 18; further out, at road speeds,
 * the lanes are drawn wider than life so they can still be told apart.
 */
private fun meters(prop: String): Expression = Expression.interpolate(
    Expression.exponential(2f), Expression.zoom(),
    Expression.stop(14.4f, Expression.product(Expression.get(prop), Expression.literal(1.1f))),
    Expression.stop(16, Expression.product(Expression.get(prop), Expression.literal(1.9f))),
    Expression.stop(18, Expression.product(Expression.get(prop), Expression.literal(3.9f))),
    Expression.stop(20, Expression.product(Expression.get(prop), Expression.literal(15.5f))),
)

/** The road itself with its painted lines, shown close in. Added under [above], so the route stays on top. */
internal fun addLaneLayers(style: Style, above: String?, night: Boolean) {
    style.addSource(GeoJsonSource("lanes"))
    fun only(kind: String) = Expression.eq(Expression.get("kind"), Expression.literal(kind))
    fun add(layer: LineLayer) {
        layer.minZoom = 14.2f
        if (above != null) style.addLayerBelow(layer, above) else style.addLayer(layer)
    }
    add(LineLayer("lane-road", "lanes").apply { setFilter(only("road")) }.withProperties(
        PropertyFactory.lineColor(if (night) 0xFF2B2F36.toInt() else 0xFF8D949E.toInt()),
        PropertyFactory.lineWidth(meters("m")), PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
    ))
    listOf("edge" to 0xB3FFFFFF.toInt(), "yellow" to 0xFFE8B93C.toInt(), "dash" to 0xCCFFFFFF.toInt()).forEach { (kind, color) ->
        add(LineLayer("lane-$kind", "lanes").apply { setFilter(only(kind)) }.withProperties(
            PropertyFactory.lineColor(color), PropertyFactory.lineWidth(1.6f), PropertyFactory.lineOffset(meters("m")),
        ).apply { if (kind == "dash") setProperties(PropertyFactory.lineDasharray(arrayOf(7f, 9f))) })
    }
}

/** Lanes show from the usual driving zoom on a route, and only right up close otherwise, where they'd clutter. */
internal fun showLanes(style: Style, navigating: Boolean) {
    listOf("road", "edge", "yellow", "dash").forEach { style.getLayer("lane-$it")?.minZoom = if (navigating) 14.2f else 18f }
}

/** One line for the road and one for each painted line on it. Offsets to the right of travel are positive. */
internal fun laneFeatures(roads: List<SpeedLimitRepo.LaneRoad>): FeatureCollection {
    val out = ArrayList<Feature>()
    roads.forEach { r ->
        val line = LineString.fromLngLats((0 until r.pts.size / 2).map { Point.fromLngLat(r.pts[it * 2 + 1], r.pts[it * 2]) })
        fun add(kind: String, m: Double) {
            out += Feature.fromGeometry(line).apply { addStringProperty("kind", kind); addNumberProperty("m", m) }
        }
        val half = r.lanes * LANE_M / 2
        add("road", r.lanes * LANE_M + 1.0)
        add(if (r.oneway) "yellow" else "edge", -half)
        add("edge", half)
        for (i in 1 until r.lanes) add(if (i == r.backward) "yellow" else "dash", -half + i * LANE_M)
    }
    return FeatureCollection.fromFeatures(out)
}
