package com.driveos.service

import com.driveos.data.Fix
import org.json.JSONObject
import java.util.PriorityQueue
import kotlin.math.*

/** A bounded car graph. Keep the incoming edge in the search state for turn restrictions. */
internal class LocalRoads(raw: String, val box: RoadBox) {
    private class Node(val id: Long, val lat: Double, val lon: Double) {
        val out = mutableListOf<Edge>()
    }
    private class Road(val id: Long, val name: String, val speed: Double, val toll: Boolean)
    private class Edge(val from: Node, val to: Node, val road: Road, val length: Double)
    private class Rule(val from: Long, val to: Long, val only: Boolean)
    private val nodes = HashMap<Long, Node>()
    private val rules = HashMap<Long, MutableList<Rule>>()
    private val blocked = HashSet<Long>()
    private val addresses = mutableListOf<Place>()
    private val places = mutableListOf<Place>()
    private val scale = cos(Math.toRadians(box.lat)) * 111320
    private fun distance(a: Node, b: Node) = hypot((a.lat-b.lat)*111320, (a.lon-b.lon)*scale)

    init {
        val root = JSONObject(raw)
        require(!root.has("remark"))
        val data = root.getJSONArray("elements")
        val ways = mutableListOf<JSONObject>()
        for (i in 0 until data.length()) {
            val e = data.getJSONObject(i)
            val tags = e.optJSONObject("tags")
            val id = e.getLong("id")
            when (e.getString("type")) {
                "node" -> {
                    val lat = e.getDouble("lat")
                    val lon = e.getDouble("lon")
                    if (!box.contains(lat, lon)) continue
                    if (tags != null) {
                        addPlace(tags, lat, lon)
                        if (tags.has("barrier") && tags.optString("barrier") !in listOf("cattle_grid", "entrance", "toll_booth") ||
                            !accessible(tags)) continue
                    }
                    nodes[id] = Node(id, lat, lon)
                }
                "way" -> if (tags != null) {
                    val center = e.optJSONObject("center")
                    if (center != null) addPlace(tags, center.getDouble("lat"), center.getDouble("lon"))
                    else if (tags.has("highway")) ways.add(e)
                }
                "relation" -> {
                    val members = e.getJSONArray("members")
                    val roles = (0 until members.length()).map { members.getJSONObject(it) }
                    val via = roles.singleOrNull { it.optString("role") == "via" && it.optString("type") == "node" }
                    val restriction = tags?.optString("restriction:motorcar")?.ifBlank { null }
                        ?: tags?.optString("restriction").orEmpty()
                    val from = roles.filter { it.optString("role") == "from" }
                    val to = roles.filter { it.optString("role") == "to" }
                    if (via == null || restriction.isBlank()) {
                        // Unsupported via-way or conditional restrictions: exclude the approach.
                        from.forEach { blocked.add(it.getLong("ref")) }
                    } else for (a in from) for (b in to) {
                        rules.getOrPut(via.getLong("ref")) { mutableListOf() }
                            .add(Rule(a.getLong("ref"), b.getLong("ref"), restriction.startsWith("only_")))
                    }
                }
            }
        }
        ways.forEach { addRoad(it) }
        require(nodes.values.any { it.out.isNotEmpty() })
    }

    private fun accessible(t: JSONObject): Boolean {
        val keys = listOf("motorcar", "motor_vehicle", "vehicle", "access")
        val access = keys.firstOrNull { t.has(it) }?.let { t.optString(it) }
        return (access == null || access in listOf("yes", "permissive", "designated")) &&
            keys.none { t.has("$it:conditional") }
    }

    private fun addPlace(t: JSONObject, lat: Double, lon: Double) {
        if (!box.contains(lat, lon)) return
        val address = listOf("addr:housenumber","addr:street","addr:city").map { t.optString(it) }
            .filter { it.isNotBlank() }.joinToString(" ")
        val category = when (val a = t.optString("amenity")) {
            "fuel" -> "gas station"
            "cafe" -> "coffee"
            "fast_food" -> "restaurant"
            else -> a
        }
        val name = t.optString("name").ifBlank { address.ifBlank { category } }
        if (t.optString("addr:street").isNotBlank()) {
            val line = listOf(t.optString("addr:housenumber"), t.optString("addr:street")).filter { it.isNotBlank() }.joinToString(" ")
            val detail = listOf(line,t.optString("addr:city"),t.optString("addr:state"),t.optString("addr:postcode"))
                .filter { it.isNotBlank() }.joinToString(", ")
            addresses += Place(if (t.optString("addr:housenumber").isBlank()) "" else t.optString("name"),detail,lat,lon)
        }
        if (name.isNotBlank()) places += Place(name,
            listOf(category, address, "Offline").filter { it.isNotBlank() && it != name }.joinToString(" · "), lat, lon)
    }

    fun addresses(pin: MapPin) = addresses.mapNotNull { p ->
        val distance = pin.distance(p.lat,p.lon)
        if (distance > 100) null else MapAddress.Result(p.name,p.detail,distance,p.name.isNotBlank())
    }

    fun search(q: String): List<Place> {
        val words = q.trim().split(Regex("\\s+"))
        return places.asSequence().filter { p -> words.all { p.name.contains(it,true) || p.detail.contains(it,true) } }
            .distinctBy { it.name to it.detail }.take(40).toList()
    }

    private fun addRoad(e: JSONObject) {
        val t = e.getJSONObject("tags")
        val id = e.getLong("id")
        if (id in blocked || !accessible(t) || t.optString("area") == "yes" || t.has("oneway:conditional")) return
        val highway = t.getString("highway")
        val direction = t.optString("oneway:motor_vehicle").ifBlank { t.optString("oneway") }.ifBlank {
            if (highway == "motorway" || t.optString("junction") == "roundabout") "yes" else "no"
        }
        val speed = when (highway) {
            "motorway" -> 95
            "trunk" -> 75
            "primary", "secondary" -> 50
            "residential", "unclassified", "tertiary", "motorway_link", "trunk_link", "primary_link", "secondary_link", "tertiary_link" -> 32
            "living_street", "service" -> 12
            else -> return
        }
        val road = Road(id, t.optString("name").ifBlank { t.optString("ref") }, speed / 3.6, t.optString("toll") == "yes")
        val ids = e.getJSONArray("nodes")
        for (i in 1 until ids.length()) {
            val a = nodes[ids.getLong(i-1)] ?: continue
            val b = nodes[ids.getLong(i)] ?: continue
            val m = distance(a,b)
            if (m < 0.1) continue
            if (direction in listOf("yes","true","1","no","false","0")) a.out += Edge(a,b,road,m)
            if (direction in listOf("-1","no","false","0")) b.out += Edge(b,a,road,m)
        }
        if (road.name.isNotBlank()) {
            val a = nodes[ids.getLong(ids.length()/2)] ?: return
            places.add(Place(road.name, "Offline street", a.lat, a.lon))
        }
    }

    // Project onto the nearest segment, so long roads need no artificial GPS connector.
    private fun snap(lat: Double, lon: Double, limit: Double): Pair<Node, List<Edge>>? {
        if (!box.contains(lat, lon)) return null
        val p = Node(-1,lat,lon)
        var best = limit
        var hit: Edge? = null
        var projection = p
        for (n in nodes.values) for (e in n.out) {
            val x = (e.to.lon-n.lon)*scale
            val y = (e.to.lat-n.lat)*111320
            val t = (((lon-n.lon)*scale*x + (lat-n.lat)*111320*y)/(x*x+y*y)).coerceIn(0.0,1.0)
            val a = Node(-1,n.lat+t*(e.to.lat-n.lat),n.lon+t*(e.to.lon-n.lon))
            val m = distance(a,p)
            if (m < best) { best = m; hit = e; projection = a }
        }
        val e = hit ?: return null
        val reverse = e.to.out.filter { it.to == e.from && it.road == e.road }
        return projection to (listOf(e) + reverse)
    }

    private fun legal(a: Edge, b: Edge): Boolean {
        if (a.from == b.to || (a.from.id == -1L && a.road == b.road && distance(a.from, b.to) < b.length)) return false
        val restrictions = rules[a.to.id] ?: return true
        return restrictions.none { it.from == a.road.id && (it.only != (it.to == b.road.id)) }
    }

    private class Path(val edge: Edge, val seconds: Double, val prev: Path?)

    fun route(f: Fix, dest: Place, tolls: Boolean): Route? {
        val (start, starts) = snap(f.lat,f.lon,50.0) ?: return null
        val (end, ends) = snap(dest.lat,dest.lon,100.0) ?: return null
        val queue = PriorityQueue<Path>(compareBy { it.seconds })
        val seen = HashSet<Edge>()
        fun push(edge: Edge, prev: Path?) {
            if (edge.road.toll && !tolls) return
            queue.add(Path(edge, (prev?.seconds ?: 0.0) + edge.length/edge.road.speed, prev))
        }
        for (e in starts) {
            if (e in ends && distance(start,e.to) >= distance(end,e.to))
                push(Edge(start,end,e.road,distance(start,end)),null)
            push(Edge(start,e.to,e.road,distance(start,e.to)),null)
        }
        while (queue.isNotEmpty()) {
            val path = queue.remove()
            val edge = path.edge
            if (!seen.add(edge)) continue
            if (edge.to == end) return guidance(path,dest)
            for (next in edge.to.out) {
                if (!legal(edge,next)) continue
                if (next in ends) push(Edge(edge.to,end,next.road,distance(edge.to,end)),path)
                if (next !in seen) push(next,path)
            }
        }
        return null
    }

    private fun guidance(path: Path, dest: Place): Route? {
        val edges = generateSequence(path) { it.prev }.map { it.edge }.filter { it.length > 0.01 }.toList().asReversed()
        if (edges.isEmpty()) return null
        val points = listOf(edges.first().from) + edges.map { it.to }
        val along = DoubleArray(points.size)
        val steps = mutableListOf<NavStep>()
        val paid = mutableListOf<ClosedFloatingPointRange<Double>>()
        val times = mutableListOf<Pair<Double,Double>>()
        var seconds = 0.0
        fun bearing(e: Edge) = Math.toDegrees(atan2((e.to.lon-e.from.lon)*scale, (e.to.lat-e.from.lat)*111320))
        edges.forEachIndexed { i,e ->
            along[i+1] = along[i] + e.length
            seconds += e.length/e.road.speed
            times.add(along[i+1] to seconds)
            if (e.road.toll) paid.add(along[i]..along[i+1])
            if (i > 0) {
                val prev = edges[i-1]
                val angle = (bearing(e)-bearing(prev)+540)%360-180
                if (abs(angle) > 25 && (prev.road != e.road || e.from.out.size > 2)) {
                    val right = angle > 0
                    val turn = if (right) Turn.RIGHT else Turn.LEFT
                    val street = if (e.road.name.isBlank()) "" else " onto ${e.road.name}"
                    steps.add(NavStep("Turn " + (if (right) "right" else "left") + street,turn,along[i]))
                }
            }
        }
        steps.add(NavStep("Arrive near ${dest.name}",Turn.ARRIVE,along.last()))
        return Route(points.map { it.lat }.toDoubleArray(),points.map { it.lon }.toDoubleArray(),
            along,steps,seconds,tolls=paid,times=times,offline=true)
    }
}

internal data class RoadBox(val lat: Double, val lon: Double, val km: Int) {
    private val dy = km / 111.32
    private val dx = dy / cos(Math.toRadians(lat))
    val south = lat-dy
    val north = lat+dy
    val west = lon-dx
    val east = lon+dx
    fun contains(y: Double,x: Double) = y in south..north && x in west..east
    val bbox get() = "$south,$west,$north,$east"
}
