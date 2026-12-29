package com.driveos.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.driveos.data.Fix
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.*
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Saved areas are separate from the temporary guidance cache. Publish only complete pairs. */
internal object OfflineAreas {
    data class Area(val id: String, val name: String, val box: RoadBox, val bytes: Long)
    val saved = MutableStateFlow<List<Area>>(emptyList())
    val progress = MutableStateFlow("")
    val message = MutableStateFlow("")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var context: Context
    private val dir get() = File(context.noBackupFilesDir, "areas").apply { mkdirs() }
    private val manager get() = OfflineManager.getInstance(context)
    private const val PREFIX = "driveos-area-"
    private val regions = mutableMapOf<String, OfflineRegion>()
    private var job: Job? = null
    private var cached: Pair<String, LocalRoads>? = null

    fun init(c: Context) {
        context = c.applicationContext
        MapLibre.getInstance(context)
        manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onError(error: String) { message.value = "Could not read downloaded maps" }
            override fun onList(regions: Array<OfflineRegion>?) {
                for (region in regions.orEmpty()) {
                    val tag = String(region.metadata)
                    if (!tag.startsWith(PREFIX)) continue
                    val id = tag.removePrefix(PREFIX)
                    if (!id.matches(Regex("[a-f0-9-]{36}"))) continue
                    val area = runCatching {
                        val j = JSONObject(File(dir, "$id.json").readText())
                        require(File(dir, "$id.roads").exists())
                        Area(id,j.getString("name"),RoadBox(j.getDouble("lat"),j.getDouble("lon"),j.getInt("km")),j.getLong("bytes"))
                    }.getOrNull()
                    if (area == null) discard(region) else {
                        OfflineAreas.regions[id] = region
                        saved.value = saved.value + area
                    }
                }
            }
        })
    }

    fun online(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        return cm?.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    @Synchronized private fun graph(a: Area): LocalRoads {
        cached?.takeIf { it.first == a.id }?.let { return it.second }
        return LocalRoads(File(dir, "${a.id}.roads").readText(), a.box).also { cached = a.id to it }
    }

    fun addresses(pin: MapPin) = saved.value.filter { it.box.contains(pin.lat,pin.lon) }
        .flatMap { runCatching { graph(it).addresses(pin) }.getOrDefault(emptyList()) }

    fun search(q: String) = saved.value.flatMap { runCatching { graph(it).search(q) }.getOrDefault(emptyList()) }

    fun route(f: Fix, dest: Place, tolls: Boolean): Route? {
        for (a in saved.value) {
            if (!a.box.contains(f.lat,f.lon) || !a.box.contains(dest.lat,dest.lon)) continue
            runCatching { graph(a).route(f,dest,tolls) }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun roads(box: RoadBox): String {
        val servers = if (box.lat in 45.82..47.81 && box.lon in 5.96..10.49)
            listOf("overpass.osm.ch", "overpass-api.de")
        else listOf("overpass-api.de", "overpass.private.coffee")
        for (server in servers) {
            val raw = try { request(box, server) } catch (_: java.io.IOException) { continue }
            if (raw.trimStart().startsWith("{") && !raw.contains("\"remark\":")) return raw
        }
        error("Road service unavailable")
    }

    private fun request(box: RoadBox, server: String): String {
        val query = """[out:json][timeout:25][bbox:${box.bbox}];
            way[highway~"^(motorway|trunk|primary|secondary|tertiary)(_link)?$|^(residential|service|living_street|unclassified)$"]->.r;
            (.r;node(w.r);rel(bw.r)[type=restriction];node[amenity];node[shop];node["addr:housenumber"];);out body qt;
            (way[amenity];way[shop];way["addr:housenumber"];);out center qt;"""
        val url = "https://$server/api/interpreter?data=" + URLEncoder.encode(query, "UTF-8")
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 12_000
        c.readTimeout = 45_000
        c.setRequestProperty("User-Agent", "DriveOS/0.2 (personal car head unit)")
        try {
            return c.inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(8192)
                buildString {
                    while (true) {
                        val n = reader.read(buffer)
                        if (n < 0) break
                        require(length + n <= 6_000_000) { "Area too dense" }
                        append(buffer,0,n)
                    }
                }
            }
        } finally { c.disconnect() }
    }

    fun download(center: Place, km: Int) {
        if (job?.isActive == true) return
        val box = RoadBox(center.lat,center.lon,km)
        if (box.north > 85 || box.south < -85 || box.east > 180 || box.west < -180) {
            message.value = "Outside supported map bounds"
            return
        }
        if (!online() || dir.usableSpace < 256L * 1024 * 1024) {
            message.value = "Connect to internet and keep 256 MB free"
            return
        }
        val id = UUID.randomUUID().toString()
        job = scope.launch {
            val file = File(dir, "$id.roads")
            val info = File(dir, "$id.json")
            message.value = ""
            progress.value = "Downloading roads and places…"
            try {
                withContext(Dispatchers.IO) {
                    val raw = roads(box)
                    LocalRoads(raw,box)
                    file.writeText(raw)
                }
                progress.value = "Preparing map…"
                val size = withTimeout(300_000) { tiles(id,box) } + file.length()
                val name = center.name.take(42)
                info.writeText(JSONObject().put("name",name).put("bytes",size).put("lat",box.lat)
                    .put("lon",box.lon).put("km",km).toString())
                saved.value = saved.value + Area(id,name,box,size)
                message.value = "Available offline"
            } catch (e: Exception) {
                discard(regions.remove(id))
                file.delete()
                info.delete()
                message.value = when {
                    e is TimeoutCancellationException -> "Map timed out. Try again later."
                    e is CancellationException -> "Download canceled"
                    e.message == "Road service unavailable" -> "Road service busy. Try again later."
                    e.message == "Area too dense" -> "Too many roads. Choose a smaller area."
                    else -> "Download failed. Check connection or try a smaller area later."
                }
            } finally { progress.value = "" }
        }
    }

    fun cancel() { job?.cancel() }

    private suspend fun tiles(id: String, b: RoadBox): Long = suspendCancellableCoroutine { result ->
        val bounds = LatLngBounds.from(b.north,b.east,b.south,b.west)
        val def = OfflineTilePyramidRegionDefinition("asset://map_day.json",bounds,6.0,14.0,context.resources.displayMetrics.density)
        fun fail() { if (result.isActive) result.resumeWithException(IllegalStateException("Map unavailable")) }
        manager.createOfflineRegion(def, (PREFIX+id).toByteArray(), object : OfflineManager.CreateOfflineRegionCallback {
            override fun onError(error: String) = fail()
            override fun onCreate(region: OfflineRegion) {
                if (!result.isActive) return discard(region)
                regions[id] = region
                region.setObserver(object : OfflineRegion.OfflineRegionObserver {
                    override fun onStatusChanged(status: OfflineRegionStatus) {
                        if (!result.isActive) return
                        progress.value = "Map · ${status.completedResourceCount} resources · ${status.completedResourceSize/1048576} MB"
                        if (status.completedResourceSize > 100L * 1048576) return fail()
                        if (status.isComplete && status.completedTileCount > 0) {
                            region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                            result.resume(status.completedResourceSize)
                        }
                    }
                    override fun onError(error: OfflineRegionError) {
                        if (result.isActive) progress.value = "Map interrupted · retrying…"
                    }
                    override fun mapboxTileCountLimitExceeded(limit: Long) = fail()
                })
                region.setDownloadState(OfflineRegion.STATE_ACTIVE)
            }
        })
    }

    private fun discard(region: OfflineRegion?) {
        region ?: return
        region.setDownloadState(OfflineRegion.STATE_INACTIVE)
        region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
            override fun onDelete() = Unit
            override fun onError(error: String) { message.value = "Map cleanup pending" }
        })
    }

    fun remove(area: Area) {
        saved.value = saved.value - area
        File(dir, "${area.id}.json").delete()
        File(dir, "${area.id}.roads").delete()
        if (cached?.first == area.id) cached = null
        discard(regions.remove(area.id))
        message.value = ""
    }
}
