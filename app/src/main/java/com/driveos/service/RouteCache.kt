package com.driveos.service

import android.content.Context
import org.maplibre.android.offline.*
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlinx.coroutines.flow.MutableStateFlow

/** Main-thread owner of a rolling base-map download. Route instructions already live in NavRepo. */
class RouteCache(context: Context) {
    private val manager = OfflineManager.getInstance(context.applicationContext)
    private val tag = "driveos-route-v1".toByteArray()
    private var previous: OfflineRegion? = null
    private var current: OfflineRegion? = null
    private var generation = 0
    private var key: String? = null
    val ready = MutableStateFlow(false)

    init {
        // Remove only our own regions left by process death.
        manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(regions: Array<OfflineRegion>?) {
                regions?.filter { it.metadata.contentEquals(tag) }?.forEach { discard(it) }
            }
            override fun onError(error: String) = Unit
        })
    }

    private fun discard(region: OfflineRegion?) {
        region ?: return
        region.setDownloadState(OfflineRegion.STATE_INACTIVE)
        region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
            override fun onDelete() = Unit
            override fun onError(error: String) = Unit
        })
    }

    fun clear() {
        generation++
        discard(previous)
        discard(current)
        current = null
        previous = null
        key = null
        ready.value = false
    }

    fun prepare(route: Route, start: Double, style: String, ratio: Float) {
        val points = corridor(route, start)
        if (points.size < 2) return
        val next = "$style:${points.hashCode()}"
        if (key == next) return
        key = next
        val request = ++generation
        if (ready.value) previous = current else discard(current)
        current = null
        ready.value = false
        val definition = OfflineGeometryRegionDefinition(style, LineString.fromLngLats(points), 8.0, 14.0, ratio)
        manager.createOfflineRegion(definition, tag, object : OfflineManager.CreateOfflineRegionCallback {
            override fun onError(error: String) { if (generation == request) key = null }
            override fun onCreate(region: OfflineRegion) {
                if (generation != request) return discard(region)
                current = region
                region.setObserver(object : OfflineRegion.OfflineRegionObserver {
                    override fun onStatusChanged(status: OfflineRegionStatus) {
                        if (generation != request || ready.value) return
                        if (status.isComplete || status.completedResourceSize >= 32L * 1024 * 1024) {
                            region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                            ready.value = status.isComplete
                            if (ready.value) {
                                discard(previous)
                                previous = null
                            }
                        }
                    }
                    override fun onError(error: OfflineRegionError) = Unit // SDK retries transient failures
                    override fun mapboxTileCountLimitExceeded(limit: Long) {
                        if (generation == request) region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                    }
                })
                region.setDownloadState(OfflineRegion.STATE_ACTIVE)
            }
        })
    }
}

/** Clip even a long, sparsely sampled highway segment to the next 20 km. */
internal fun corridor(route: Route, start: Double): List<Point> = buildList {
    val end = minOf(route.meters, start + 20_000)
    for (i in 1 until route.along.size) {
        val a = route.along[i - 1]
        val b = route.along[i]
        if (a >= end) break
        if (b <= start || b <= a) continue
        fun at(m: Double): Point {
            val t = (m - a) / (b - a)
            fun interpolate(v: DoubleArray) = v[i - 1] + t * (v[i] - v[i - 1])
            return Point.fromLngLat(interpolate(route.lons), interpolate(route.lats))
        }
        if (isEmpty()) add(at(maxOf(start, a)))
        add(at(minOf(end, b)))
    }
}
