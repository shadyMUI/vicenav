package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.map.MvtLayer
import com.vicemaps.vicenav.map.MvtReader
import com.vicemaps.vicenav.routing.model.RouteResult
import com.vicemaps.vicenav.routing.model.RouteStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.PriorityQueue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

/** Offline route calculation failed; [message] is shown to the user. */
class OfflineRoutingException(message: String) : Exception(message)

/**
 * Speed (km/h) of a road class for a travel mode, `null` when that mode may not use it.
 * Classes are the OpenMapTiles `transportation.class` values.
 */
internal object OfflineRoadProfile {
    fun speedKmh(mode: TravelMode, roadClass: String, ramp: Boolean, footAllowed: Boolean, bikeAllowed: Boolean): Double? =
        when (mode) {
            TravelMode.CAR -> when (roadClass) {
                "motorway" -> if (ramp) 60.0 else 110.0
                "trunk" -> if (ramp) 50.0 else 90.0
                "primary" -> 60.0
                "secondary" -> 50.0
                "tertiary" -> 45.0
                "minor" -> 30.0
                "service" -> 15.0
                else -> null
            }
            TravelMode.BIKE -> when (roadClass) {
                "motorway", "trunk" -> null
                "primary", "secondary", "tertiary" -> 18.0
                "minor", "service" -> 16.0
                "track" -> 12.0
                "path" -> if (bikeAllowed) 14.0 else null
                else -> null
            }
            TravelMode.FOOT -> when (roadClass) {
                "motorway", "trunk" -> null
                "primary", "secondary", "tertiary", "minor", "service", "track" -> 4.8
                "path" -> if (footAllowed) 4.8 else null
                else -> null
            }
            TravelMode.TRANSIT -> null
        }

    fun maxSpeedKmh(mode: TravelMode): Double = when (mode) {
        TravelMode.CAR -> 110.0
        TravelMode.BIKE -> 18.0
        else -> 4.8
    }
}

/**
 * Road network built from the `transportation` layer of z14 OpenMapTiles vector tiles, in global
 * tile units (4096 per tile). Tiles drop junction vertices that lie on straight lines, so the
 * builder adds a node wherever two roads on the same level cross and joins dead-end road ends
 * lying on another road (within ~1.7 m); bridges and tunnels are never joined by crossing.
 */
internal class RoadGraphBuilder(private val mode: TravelMode, private val zoom: Int = 14) {
    private val nodeIndex = HashMap<Long, Int>()
    private val nodeX = IntList()
    private val nodeY = IntList()
    private val edgeFrom = IntList()
    private val edgeTo = IntList()
    private val edgeSeconds = DoubleList()
    private val edgeMeters = DoubleList()
    private val edgeOneway = IntList() // 1 forward only, -1 backward only, 0 both
    private val edgeName = IntList()
    private val names = ArrayList<String>().apply { add("") }
    private val nameIds = HashMap<String, Int>().apply { put("", 0) }
    private val pairNames = HashMap<Long, Int>()
    private val vertexNames = HashMap<Long, Int>()
    private val scale = (TILE_UNITS shl zoom).toDouble()

    private class Segment(
        val ax: Int, val ay: Int, val bx: Int, val by: Int,
        val aClipped: Boolean, val bClipped: Boolean,
        val level: Int, val crossable: Boolean,
        val seconds: Double, val oneway: Int,
    ) {
        val splits = ArrayList<Long>(0)
    }

    /** Adds the roads of tile [x],[y]; [names] (optional) labels them. */
    fun addTile(x: Int, y: Int, transportation: MvtLayer?, names: MvtLayer?) {
        names?.let { addNames(x, y, it) }
        val layer = transportation ?: return
        val factor = TILE_UNITS.toDouble() / layer.extent
        val originX = x * TILE_UNITS
        val originY = y * TILE_UNITS
        val segments = ArrayList<Segment>()
        val vertexUse = HashMap<Long, Int>()
        val lineEnds = ArrayList<Long>()
        for (feature in layer.features) {
            if (feature.type != 2) continue
            val roadClass = feature.string("class") ?: continue
            if (feature.string("access") == "no") continue
            val speed = OfflineRoadProfile.speedKmh(
                mode = mode,
                roadClass = roadClass,
                ramp = feature.int("ramp") == 1,
                footAllowed = feature.string("foot") != "no",
                bikeAllowed = feature.string("bicycle") != "no",
            ) ?: continue
            val brunnel = feature.string("brunnel")
            val level = (feature.int("layer") ?: 0) * 4 + when (brunnel) {
                "bridge" -> 1
                "tunnel" -> 2
                else -> 0
            }
            val crossable = brunnel != "bridge" && brunnel != "tunnel"
            val oneway = when {
                mode == TravelMode.FOOT -> 0
                mode == TravelMode.BIKE && roadClass == "path" -> 0
                else -> feature.int("oneway") ?: 0
            }
            for (part in feature.parts) {
                val count = part.size / 2
                if (count < 2) continue
                for (i in 0 until count - 1) {
                    val clipped = clip(
                        part[2 * i] * factor, part[2 * i + 1] * factor,
                        part[2 * i + 2] * factor, part[2 * i + 3] * factor,
                    ) ?: continue
                    val ax = originX + clipped[0].roundToInt()
                    val ay = originY + clipped[1].roundToInt()
                    val bx = originX + clipped[2].roundToInt()
                    val by = originY + clipped[3].roundToInt()
                    if (ax == bx && ay == by) continue
                    val meters = metersBetween(ax, ay, bx, by)
                    segments.add(
                        Segment(
                            ax, ay, bx, by,
                            aClipped = clipped[4] > 0.5, bClipped = clipped[5] > 0.5,
                            level = level, crossable = crossable,
                            seconds = meters / (speed / 3.6), oneway = oneway,
                        ),
                    )
                    vertexUse.merge(key(ax, ay), 1, Int::plus)
                    vertexUse.merge(key(bx, by), 1, Int::plus)
                }
                lineEnds.add(key(originX + (part[0] * factor).roundToInt(), originY + (part[1] * factor).roundToInt()))
                lineEnds.add(
                    key(
                        originX + (part[2 * count - 2] * factor).roundToInt(),
                        originY + (part[2 * count - 1] * factor).roundToInt(),
                    ),
                )
            }
        }
        repairJunctions(segments, vertexUse, lineEnds)
        for (segment in segments) addSegmentEdges(segment)
    }

    private fun addNames(x: Int, y: Int, layer: MvtLayer) {
        val factor = TILE_UNITS.toDouble() / layer.extent
        for (feature in layer.features) {
            val name = feature.string("name")?.trim()?.takeIf { it.isNotEmpty() }
                ?: feature.string("ref")?.trim()?.takeIf { it.isNotEmpty() }
                ?: continue
            val id = nameIds.getOrPut(name) { names.add(name); names.lastIndex }
            for (part in feature.parts) {
                var previous: Long? = null
                for (i in 0 until part.size / 2) {
                    val k = key(x * TILE_UNITS + (part[2 * i] * factor).roundToInt(), y * TILE_UNITS + (part[2 * i + 1] * factor).roundToInt())
                    vertexNames[k] = id
                    previous?.let { pairNames[pairKey(it, k)] = id }
                    previous = k
                }
            }
        }
    }

    /** Splits segments at same-level crossings and at dead ends lying on another segment. */
    private fun repairJunctions(segments: List<Segment>, vertexUse: Map<Long, Int>, lineEnds: List<Long>) {
        if (segments.isEmpty()) return
        val grid = HashMap<Long, MutableList<Int>>()
        segments.forEachIndexed { index, s ->
            for (cx in floorDiv(min(s.ax, s.bx)) .. floorDiv(max(s.ax, s.bx))) {
                for (cy in floorDiv(min(s.ay, s.by)) .. floorDiv(max(s.ay, s.by))) {
                    grid.getOrPut(cellKey(cx, cy)) { ArrayList() }.add(index)
                }
            }
        }
        val checked = HashSet<Long>()
        for (ids in grid.values) {
            for (i in ids.indices) for (j in i + 1 until ids.size) {
                val a = ids[i]
                val b = ids[j]
                val pair = (min(a, b).toLong() shl 32) or max(a, b).toLong()
                if (!checked.add(pair)) continue
                val s1 = segments[a]
                val s2 = segments[b]
                if (s1.level != s2.level || !s1.crossable || !s2.crossable) continue
                val cross = intersect(s1, s2) ?: continue
                s1.splits.add(cross)
                s2.splits.add(cross)
            }
        }
        for (end in lineEnds.toSet()) {
            if ((vertexUse[end] ?: 0) != 1) continue
            val ex = (end ushr 32).toInt()
            val ey = end.toInt()
            for (cx in floorDiv(ex) - 1..floorDiv(ex) + 1) for (cy in floorDiv(ey) - 1..floorDiv(ey) + 1) {
                for (index in grid[cellKey(cx, cy)].orEmpty()) {
                    val s = segments[index]
                    if ((s.ax == ex && s.ay == ey) || (s.bx == ex && s.by == ey)) continue
                    if (isNear(ex, ey, s)) s.splits.add(end)
                }
            }
        }
    }

    private fun addSegmentEdges(s: Segment) {
        val start = key(s.ax, s.ay)
        val end = key(s.bx, s.by)
        val nameId = pairNames[pairKey(start, end)]
            ?: vertexNames[start]?.takeIf { it == vertexNames[end] }
            ?: 0
        val points = ArrayList<Long>(s.splits.size + 2)
        points.add(start)
        s.splits.distinct()
            .sortedBy { p -> sq((p ushr 32).toInt() - s.ax) + sq(p.toInt() - s.ay) }
            .forEach { points.add(it) }
        points.add(end)
        val total = metersBetween(s.ax, s.ay, s.bx, s.by).coerceAtLeast(0.01)
        for (i in 0 until points.size - 1) {
            val p = points[i]
            val q = points[i + 1]
            if (p == q) continue
            val px = (p ushr 32).toInt()
            val py = p.toInt()
            val qx = (q ushr 32).toInt()
            val qy = q.toInt()
            val from = nodeFor(px, py, snap = i == 0 && s.aClipped)
            val to = nodeFor(qx, qy, snap = i == points.size - 2 && s.bClipped)
            if (from == to) continue
            val meters = metersBetween(px, py, qx, qy)
            edgeFrom.add(from)
            edgeTo.add(to)
            edgeMeters.add(meters)
            edgeSeconds.add(s.seconds * meters / total)
            edgeOneway.add(s.oneway)
            edgeName.add(nameId)
        }
    }

    /** Node at a global point; clipped tile-border points snap to a neighbour within 1 unit. */
    private fun nodeFor(x: Int, y: Int, snap: Boolean): Int {
        nodeIndex[key(x, y)]?.let { return it }
        if (snap) {
            for (dx in -1..1) for (dy in -1..1) {
                nodeIndex[key(x + dx, y + dy)]?.let { return it }
            }
        }
        val id = nodeX.size
        nodeX.add(x)
        nodeY.add(y)
        nodeIndex[key(x, y)] = id
        return id
    }

    fun build(): RoadGraph {
        val n = nodeX.size
        val degree = IntArray(n)
        val outCount = IntArray(n + 1)
        for (e in 0 until edgeFrom.size) {
            degree[edgeFrom[e]]++
            degree[edgeTo[e]]++
            if (edgeOneway[e] >= 0) outCount[edgeFrom[e] + 1]++
            if (edgeOneway[e] <= 0) outCount[edgeTo[e] + 1]++
        }
        for (i in 1..n) outCount[i] += outCount[i - 1]
        val fill = outCount.copyOf()
        val target = IntArray(outCount[n])
        val via = IntArray(outCount[n])
        for (e in 0 until edgeFrom.size) {
            if (edgeOneway[e] >= 0) {
                val slot = fill[edgeFrom[e]]++
                target[slot] = edgeTo[e]
                via[slot] = e
            }
            if (edgeOneway[e] <= 0) {
                val slot = fill[edgeTo[e]]++
                target[slot] = edgeFrom[e]
                via[slot] = e
            }
        }
        val lat = DoubleArray(n) { latOf(nodeY[it]) }
        val lon = DoubleArray(n) { lonOf(nodeX[it]) }
        return RoadGraph(
            lat, lon, degree, outCount, target, via,
            edgeSeconds.toArray(), edgeMeters.toArray(), edgeName.toArray(), names.toList(),
            edgeFrom.toArray(), edgeTo.toArray(), edgeOneway.toArray(),
        )
    }

    private fun latOf(y: Int): Double = Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * y / scale))))
    private fun lonOf(x: Int): Double = x / scale * 360.0 - 180.0

    private fun metersBetween(ax: Int, ay: Int, bx: Int, by: Int): Double =
        GeoPoint(latOf(ay), lonOf(ax)).distanceTo(GeoPoint(latOf(by), lonOf(bx)))

    private fun intersect(s1: Segment, s2: Segment): Long? {
        val d = (s1.bx - s1.ax).toDouble() * (s2.by - s2.ay) - (s1.by - s1.ay).toDouble() * (s2.bx - s2.ax)
        if (d == 0.0) return null
        val t = ((s2.ax - s1.ax).toDouble() * (s2.by - s2.ay) - (s2.ay - s1.ay).toDouble() * (s2.bx - s2.ax)) / d
        val u = ((s2.ax - s1.ax).toDouble() * (s1.by - s1.ay) - (s2.ay - s1.ay).toDouble() * (s1.bx - s1.ax)) / d
        if (t <= 0.0 || t >= 1.0 || u <= 0.0 || u >= 1.0) return null
        return key((s1.ax + t * (s1.bx - s1.ax)).roundToInt(), (s1.ay + t * (s1.by - s1.ay)).roundToInt())
    }

    private fun isNear(ex: Int, ey: Int, s: Segment): Boolean {
        val dx = (s.bx - s.ax).toDouble()
        val dy = (s.by - s.ay).toDouble()
        val lengthSq = dx * dx + dy * dy
        if (lengthSq == 0.0) return false
        val t = ((ex - s.ax) * dx + (ey - s.ay) * dy) / lengthSq
        if (t <= 0.0 || t >= 1.0) return false
        val px = s.ax + t * dx - ex
        val py = s.ay + t * dy - ey
        return px * px + py * py <= JOIN_TOLERANCE_UNITS * JOIN_TOLERANCE_UNITS
    }

    companion object {
        const val TILE_UNITS = 4096
        private const val CELL_UNITS = 64
        private const val JOIN_TOLERANCE_UNITS = 4.0

        fun key(x: Int, y: Int): Long = (x.toLong() shl 32) or (y.toLong() and 0xffffffffL)
        private fun pairKey(a: Long, b: Long): Long = (min(a, b) * 31) xor max(a, b)
        private fun cellKey(cx: Int, cy: Int): Long = (cx.toLong() shl 32) or (cy.toLong() and 0xffffffffL)
        private fun floorDiv(v: Int): Int = Math.floorDiv(v, CELL_UNITS)
        private fun sq(v: Int): Long = v.toLong() * v

        /**
         * Liang-Barsky clip of a segment to the tile square [0, TILE_UNITS]; returns
         * `[ax, ay, bx, by, aClipped, bClipped]` or `null` when it lies outside.
         */
        internal fun clip(x0: Double, y0: Double, x1: Double, y1: Double): DoubleArray? {
            val size = TILE_UNITS.toDouble()
            var t0 = 0.0
            var t1 = 1.0
            val dx = x1 - x0
            val dy = y1 - y0
            val p = doubleArrayOf(-dx, dx, -dy, dy)
            val q = doubleArrayOf(x0, size - x0, y0, size - y0)
            for (i in 0 until 4) {
                if (p[i] == 0.0) {
                    if (q[i] < 0.0) return null
                } else {
                    val r = q[i] / p[i]
                    if (p[i] < 0) {
                        if (r > t1) return null
                        if (r > t0) t0 = r
                    } else {
                        if (r < t0) return null
                        if (r < t1) t1 = r
                    }
                }
            }
            return doubleArrayOf(
                x0 + t0 * dx, y0 + t0 * dy, x0 + t1 * dx, y0 + t1 * dy,
                if (t0 > 0.0) 1.0 else 0.0, if (t1 < 1.0) 1.0 else 0.0,
            )
        }
    }
}

/** Compact directed road graph (CSR adjacency) with node positions and edge costs. */
internal class RoadGraph(
    val lat: DoubleArray,
    val lon: DoubleArray,
    val degree: IntArray,
    private val offsets: IntArray,
    private val targets: IntArray,
    private val viaEdge: IntArray,
    private val edgeSeconds: DoubleArray,
    private val edgeMeters: DoubleArray,
    private val edgeName: IntArray,
    private val names: List<String>,
    private val edgeFrom: IntArray = IntArray(0),
    private val edgeTo: IntArray = IntArray(0),
    private val edgeOneway: IntArray = IntArray(0),
) {
    val size: Int get() = lat.size

    /**
     * A point projected on edge [edge] at fraction [t] from its start node.
     *
     * @property meters distance from the original point to the road
     */
    class Snap(val edge: Int, val t: Double, val meters: Double, val point: GeoPoint)

    fun edgeStart(edge: Int): Int = edgeFrom[edge]
    fun edgeEnd(edge: Int): Int = edgeTo[edge]
    fun edgeOneway(edge: Int): Int = edgeOneway[edge]

    /**
     * Nearest road positions to [point]: the closest edge plus others no more than
     * [SNAP_SLACK_METERS] farther (so a parallel road can be chosen, a distant one cannot).
     */
    fun snap(point: GeoPoint, maxMeters: Double, count: Int = 4, slackMeters: Double = SNAP_SLACK_METERS): List<Snap> {
        val cosLat = cos(Math.toRadians(point.lat))
        val snaps = ArrayList<Snap>()
        for (e in edgeFrom.indices) {
            val a = edgeFrom[e]
            val b = edgeTo[e]
            val ax = (lon[a] - point.lon) * 111_320.0 * cosLat
            val ay = (lat[a] - point.lat) * 111_320.0
            val bx = (lon[b] - point.lon) * 111_320.0 * cosLat
            val by = (lat[b] - point.lat) * 111_320.0
            val dx = bx - ax
            val dy = by - ay
            val lengthSq = dx * dx + dy * dy
            val t = if (lengthSq > 0) (-(ax * dx + ay * dy) / lengthSq).coerceIn(0.0, 1.0) else 0.0
            val cx = ax + t * dx
            val cy = ay + t * dy
            val d = sqrt(cx * cx + cy * cy)
            if (d <= maxMeters) {
                snaps.add(Snap(e, t, d, GeoPoint(lat[a] + (lat[b] - lat[a]) * t, lon[a] + (lon[b] - lon[a]) * t)))
            }
        }
        val best = snaps.minOfOrNull { it.meters } ?: return emptyList()
        return snaps.filter { it.meters <= best + slackMeters }.sortedBy { it.meters }.take(count)
    }

    fun point(node: Int) = GeoPoint(lat[node], lon[node])

    /** Up to [count] nodes nearest [point] within [maxMeters], with their distance. */
    fun nearestNodes(point: GeoPoint, count: Int, maxMeters: Double): List<Pair<Int, Double>> {
        val cosLat = cos(Math.toRadians(point.lat))
        val candidates = ArrayList<Pair<Int, Double>>()
        for (i in 0 until size) {
            if (degree[i] == 0) continue
            val dy = (lat[i] - point.lat) * 111_320.0
            val dx = (lon[i] - point.lon) * 111_320.0 * cosLat
            val d = sqrt(dx * dx + dy * dy)
            if (d <= maxMeters) candidates.add(i to d)
        }
        return candidates.sortedBy { it.second }.take(count)
    }

    class Path(val nodes: IntArray, val edges: IntArray, val seconds: Double)

    /** A* from any of [sources] to any of [targets] (each with an access cost in seconds). */
    fun shortestPath(sources: Map<Int, Double>, targets: Map<Int, Double>, maxSpeedKmh: Double): Path? {
        if (sources.isEmpty() || targets.isEmpty()) return null
        val goal = targets.keys.first().let(::point)
        val maxSpeed = maxSpeedKmh / 3.6
        val best = DoubleArray(size) { Double.MAX_VALUE }
        val prevNode = IntArray(size) { -1 }
        val prevEdge = IntArray(size) { -1 }
        val queue = PriorityQueue<DoubleArray>(compareBy { it[0] })
        for ((node, cost) in sources) {
            best[node] = cost
            queue.add(doubleArrayOf(cost + point(node).distanceTo(goal) / maxSpeed, node.toDouble(), cost))
        }
        var reached = -1
        var reachedCost = Double.MAX_VALUE
        while (queue.isNotEmpty()) {
            val entry = queue.poll()!!
            val node = entry[1].toInt()
            val cost = entry[2]
            if (cost > best[node]) continue
            if (entry[0] >= reachedCost) break
            targets[node]?.let { extra ->
                if (cost + extra < reachedCost) {
                    reachedCost = cost + extra
                    reached = node
                }
            }
            for (slot in offsets[node] until offsets[node + 1]) {
                val next = targets_(slot)
                val nextCost = cost + edgeSeconds[viaEdge[slot]]
                if (nextCost < best[next]) {
                    best[next] = nextCost
                    prevNode[next] = node
                    prevEdge[next] = viaEdge[slot]
                    queue.add(doubleArrayOf(nextCost + point(next).distanceTo(goal) / maxSpeed, next.toDouble(), nextCost))
                }
            }
        }
        if (reached < 0) return null
        val nodes = ArrayList<Int>()
        val edges = ArrayList<Int>()
        var cursor = reached
        while (cursor >= 0) {
            nodes.add(cursor)
            if (prevEdge[cursor] >= 0) edges.add(prevEdge[cursor])
            cursor = prevNode[cursor]
        }
        nodes.reverse()
        edges.reverse()
        return Path(nodes.toIntArray(), edges.toIntArray(), reachedCost)
    }

    private fun targets_(slot: Int): Int = targets[slot]

    companion object {
        const val SNAP_SLACK_METERS = 30.0
    }

    fun edgeMeters(edge: Int): Double = edgeMeters[edge]
    fun edgeSeconds(edge: Int): Double = edgeSeconds[edge]
    fun edgeName(edge: Int): String = names[edgeName[edge]]
}

/**
 * Turn-by-turn routing without network on the roads of the map tiles already on the phone
 * (areas seen on the map or downloaded as offline maps). Each leg loads the z14 tiles of a
 * corridor around the straight line, builds a [RoadGraph] and runs A*; maneuvers are generated
 * at junctions where the road turns or changes name. Approximate: no turn restrictions and no
 * live speeds. Used only when the online routers cannot be reached.
 */
class OfflineRouter(
    private val fetchTile: suspend (z: Int, x: Int, y: Int) -> ByteArray?,
) {
    private val gate = Semaphore(4)

    suspend fun route(
        start: GeoPoint,
        destination: GeoPoint,
        waypoints: List<GeoPoint>,
        mode: TravelMode,
        destinationName: String,
    ): RouteResult {
        if (mode == TravelMode.TRANSIT) {
            throw OfflineRoutingException("I mezzi pubblici non sono disponibili senza connessione")
        }
        val stops = listOf(start) + waypoints + destination
        val legs = stops.zipWithNext().map { (from, to) -> routeLeg(from, to, mode) }
        return withContext(Dispatchers.Default) { assemble(legs, destinationName) }
    }

    internal class Leg(val points: List<GeoPoint>, val steps: List<RouteStep>, val meters: Double, val seconds: Double)

    private suspend fun routeLeg(from: GeoPoint, to: GeoPoint, mode: TravelMode): Leg {
        val straight = from.distanceTo(to)
        if (straight > MAX_LEG_METERS) {
            throw OfflineRoutingException("Senza connessione si possono calcolare percorsi fino a 60 km")
        }
        val tiles = corridorTiles(from, to)
        val loaded = coroutineScope {
            tiles.map { (x, y) ->
                async {
                    gate.withPermit {
                        val bytes = runCatching { fetchTile(ZOOM, x, y) }.getOrNull() ?: return@withPermit null
                        withContext(Dispatchers.Default) {
                            runCatching { Triple(x, y, MvtReader.read(bytes, LAYERS)) }.getOrNull()
                        }
                    }
                }
            }.awaitAll().filterNotNull()
        }
        if (loaded.isEmpty()) throw OfflineRoutingException("Mappa di questa zona non disponibile offline")
        return withContext(Dispatchers.Default) {
            val builder = RoadGraphBuilder(mode, ZOOM)
            for ((x, y, layers) in loaded) builder.addTile(x, y, layers["transportation"], layers["transportation_name"])
            legOn(builder.build(), from, to, mode)
        }
    }

    internal fun legOn(graph: RoadGraph, from: GeoPoint, to: GeoPoint, mode: TravelMode): Leg =
        try {
            legOn(graph, from, to, mode, slack = RoadGraph.SNAP_SLACK_METERS, count = 4)
        } catch (notFound: OfflineRoutingException) {
            // The closest road piece may be an isolated fragment (a footway in a courtyard...):
            // try again from a few more roads nearby, still preferring the closest.
            if (notFound.message != NOT_FOUND) throw notFound
            legOn(graph, from, to, mode, slack = WIDE_SNAP_SLACK_METERS, count = 16)
        }

    private fun legOn(graph: RoadGraph, from: GeoPoint, to: GeoPoint, mode: TravelMode, slack: Double, count: Int): Leg {
        val startSnaps = graph.snap(from, SNAP_METERS, count, slack)
        val endSnaps = graph.snap(to, SNAP_METERS, count, slack)
        if (startSnaps.isEmpty()) throw OfflineRoutingException("Nessuna strada vicino alla partenza nelle mappe offline")
        if (endSnaps.isEmpty()) throw OfflineRoutingException("Nessuna strada vicino alla destinazione nelle mappe offline")

        // Entering the network: from the projection along the edge to one of its ends.
        val sources = HashMap<Int, Double>()
        val entry = HashMap<Int, Pair<RoadGraph.Snap, Double>>() // node -> (snap, seconds on the edge)
        for (snap in startSnaps) {
            val seconds = graph.edgeSeconds(snap.edge)
            val access = snap.meters / OFF_ROAD_SPEED
            if (graph.edgeOneway(snap.edge) >= 0) offer(sources, entry, graph.edgeEnd(snap.edge), snap, (1 - snap.t) * seconds, access)
            if (graph.edgeOneway(snap.edge) <= 0) offer(sources, entry, graph.edgeStart(snap.edge), snap, snap.t * seconds, access)
        }
        val targets = HashMap<Int, Double>()
        val exit = HashMap<Int, Pair<RoadGraph.Snap, Double>>()
        for (snap in endSnaps) {
            val seconds = graph.edgeSeconds(snap.edge)
            val access = snap.meters / OFF_ROAD_SPEED
            if (graph.edgeOneway(snap.edge) >= 0) offer(targets, exit, graph.edgeStart(snap.edge), snap, snap.t * seconds, access)
            if (graph.edgeOneway(snap.edge) <= 0) offer(targets, exit, graph.edgeEnd(snap.edge), snap, (1 - snap.t) * seconds, access)
        }

        // Start and end on the same road segment, in an allowed direction: no junction needed.
        val shared = startSnaps.firstNotNullOfOrNull { a ->
            endSnaps.firstOrNull { b ->
                b.edge == a.edge && when {
                    b.t >= a.t -> graph.edgeOneway(a.edge) >= 0
                    else -> graph.edgeOneway(a.edge) <= 0
                }
            }?.let { a to it }
        }
        val path = graph.shortestPath(sources, targets, OfflineRoadProfile.maxSpeedKmh(mode))
        if (shared != null) {
            val (a, b) = shared
            val directSeconds = abs(b.t - a.t) * graph.edgeSeconds(a.edge) + (a.meters + b.meters) / OFF_ROAD_SPEED
            if (path == null || directSeconds <= path.seconds) {
                return polylineLeg(
                    graph,
                    listOf(from, a.point, b.point, to),
                    listOf(a.meters / OFF_ROAD_SPEED, directSeconds - (a.meters + b.meters) / OFF_ROAD_SPEED, b.meters / OFF_ROAD_SPEED),
                    listOf("", graph.edgeName(a.edge), ""),
                    IntArray(4),
                )
            }
        }
        path ?: throw OfflineRoutingException(NOT_FOUND)

        val (startSnap, startEdgeSeconds) = entry.getValue(path.nodes.first())
        val (endSnap, endEdgeSeconds) = exit.getValue(path.nodes.last())
        val points = ArrayList<GeoPoint>()
        val seconds = ArrayList<Double>()
        val names = ArrayList<String>()
        val degrees = ArrayList<Int>()
        points.add(from); degrees.add(0)
        seconds.add(startSnap.meters / OFF_ROAD_SPEED); names.add(graph.edgeName(startSnap.edge))
        points.add(startSnap.point); degrees.add(0)
        seconds.add(startEdgeSeconds); names.add(graph.edgeName(startSnap.edge))
        path.nodes.forEachIndexed { k, node ->
            points.add(graph.point(node)); degrees.add(graph.degree[node])
            if (k < path.edges.size) {
                seconds.add(graph.edgeSeconds(path.edges[k])); names.add(graph.edgeName(path.edges[k]))
            }
        }
        seconds.add(endEdgeSeconds); names.add(graph.edgeName(endSnap.edge))
        points.add(endSnap.point); degrees.add(0)
        seconds.add(endSnap.meters / OFF_ROAD_SPEED); names.add("")
        points.add(to); degrees.add(0)
        return polylineLeg(graph, points, seconds, names, degrees.toIntArray())
    }

    private fun offer(
        costs: HashMap<Int, Double>,
        via: HashMap<Int, Pair<RoadGraph.Snap, Double>>,
        node: Int,
        snap: RoadGraph.Snap,
        edgeSeconds: Double,
        accessSeconds: Double,
    ) {
        val cost = edgeSeconds + accessSeconds
        if (cost < (costs[node] ?: Double.MAX_VALUE)) {
            costs[node] = cost
            via[node] = snap to edgeSeconds
        }
    }

    /**
     * Turns a polyline into a leg: [segmentSeconds] / [segmentNames] describe the segment leaving
     * each point; [degrees] is the junction degree of each point (0 when not a graph node).
     * Zero-length segments are dropped; maneuvers are placed at junctions only.
     */
    private fun polylineLeg(
        graph: RoadGraph,
        rawPoints: List<GeoPoint>,
        segmentSeconds: List<Double>,
        segmentNames: List<String>,
        degrees: IntArray,
    ): Leg {
        val points = ArrayList<GeoPoint>()
        val seconds = ArrayList<Double>()
        val names = ArrayList<String>()
        val degree = ArrayList<Int>()
        for (i in rawPoints.indices) {
            if (points.isNotEmpty() && points.last().distanceTo(rawPoints[i]) < 0.05) {
                // Same spot: merge, keeping the junction degree and the time of both segments.
                degree[degree.lastIndex] = max(degree.last(), degrees[i])
                if (i < segmentSeconds.size) {
                    seconds[seconds.lastIndex] = seconds.last() + segmentSeconds[i]
                    names[names.lastIndex] = segmentNames[i]
                }
                continue
            }
            points.add(rawPoints[i])
            degree.add(degrees[i])
            if (i < segmentSeconds.size) {
                seconds.add(segmentSeconds[i])
                names.add(segmentNames[i])
            }
        }
        if (points.size < 2) points.add(rawPoints.last())
        while (seconds.size < points.size - 1) { seconds.add(0.0); names.add("") }
        val cumulative = DoubleArray(points.size)
        for (i in 1 until points.size) cumulative[i] = cumulative[i - 1] + points[i - 1].distanceTo(points[i])

        /** First road name within [LOOKAHEAD_NAME_METERS] after point [i] (tiles leave gaps in names). */
        fun roadAhead(i: Int): String {
            var k = i
            while (k < names.size && cumulative[k] - cumulative[i] <= LOOKAHEAD_NAME_METERS) {
                names[k].takeIf { it.isNotEmpty() }?.let { return it }
                k++
            }
            return ""
        }

        data class Maneuver(val pointIndex: Int, val type: String, val modifier: String?)
        val maneuvers = mutableListOf(Maneuver(0, "depart", null))
        var currentRoad = roadAhead(0)
        for (i in 1 until points.size - 1) {
            names.getOrNull(i - 1)?.takeIf { it.isNotEmpty() }?.let { currentRoad = it }
            if (degree[i] < 3) continue
            if (cumulative.last() - cumulative[i] < MIN_STEP_METERS) continue
            val turn = turnAngle(points, cumulative, i)
            val nameOut = roadAhead(i)
            val sinceLast = cumulative[i] - cumulative[maneuvers.last().pointIndex]
            when {
                abs(turn) >= TURN_DEGREES -> {
                    val previous = maneuvers.last()
                    if (sinceLast < MIN_STEP_METERS && previous.type == "turn") {
                        // Two bends at one complex junction: one maneuver with the overall turn.
                        val overall = bearingDelta(points, cumulative, previous.pointIndex, i)
                        maneuvers[maneuvers.lastIndex] = if (abs(overall) >= TURN_DEGREES) {
                            previous.copy(modifier = modifierFor(overall))
                        } else {
                            Maneuver(previous.pointIndex, "new name", "straight")
                        }
                    } else if (sinceLast >= MIN_STEP_METERS) {
                        maneuvers.add(Maneuver(i, "turn", modifierFor(turn)))
                    }
                    if (nameOut.isNotEmpty()) currentRoad = nameOut
                }
                nameOut.isNotEmpty() && nameOut != currentRoad && sinceLast >= MIN_STEP_METERS -> {
                    maneuvers.add(Maneuver(i, "new name", "straight"))
                    currentRoad = nameOut
                }
            }
        }
        maneuvers.add(Maneuver(points.lastIndex, "arrive", null))

        val steps = maneuvers.mapIndexed { index, m ->
            val endIndex = maneuvers.getOrNull(index + 1)?.pointIndex ?: m.pointIndex
            var stepSeconds = 0.0
            for (p in m.pointIndex until endIndex) stepSeconds += seconds[p]
            RouteStep(
                index = index,
                distanceMeters = cumulative[endIndex] - cumulative[m.pointIndex],
                durationSeconds = stepSeconds,
                roadName = if (m.type == "arrive") "" else roadAhead(m.pointIndex),
                roadRef = "",
                maneuverType = m.type,
                maneuverModifier = m.modifier,
                maneuverLocation = points[m.pointIndex],
                roundaboutExit = null,
                lanes = emptyList(),
                geometryStartIndex = m.pointIndex,
            )
        }
        return Leg(points, steps, cumulative.last(), seconds.sum())
    }

    /** Turn between the road entering [from] and the road leaving [to] (for merged maneuvers). */
    private fun bearingDelta(points: List<GeoPoint>, cumulative: DoubleArray, from: Int, to: Int): Double {
        var before = from - 1
        while (before > 0 && cumulative[from] - cumulative[before] < BEARING_SPAN_METERS) before--
        var after = to + 1
        while (after < points.lastIndex && cumulative[after] - cumulative[to] < BEARING_SPAN_METERS) after++
        var delta = bearing(points[to], points[after.coerceAtMost(points.lastIndex)]) - bearing(points[before.coerceAtLeast(0)], points[from])
        while (delta > 180) delta -= 360
        while (delta <= -180) delta += 360
        return delta
    }

    /** Signed turn at point [i] in degrees (positive = right), using ~25 m before and after. */
    private fun turnAngle(points: List<GeoPoint>, cumulative: DoubleArray, i: Int): Double {
        var before = i - 1
        while (before > 0 && cumulative[i] - cumulative[before] < BEARING_SPAN_METERS) before--
        var after = i + 1
        while (after < points.lastIndex && cumulative[after] - cumulative[i] < BEARING_SPAN_METERS) after++
        val inBearing = bearing(points[before], points[i])
        val outBearing = bearing(points[i], points[after])
        var delta = outBearing - inBearing
        while (delta > 180) delta -= 360
        while (delta <= -180) delta += 360
        return delta
    }

    internal fun assemble(legs: List<Leg>, destinationName: String): RouteResult {
        val coordinates = ArrayList<GeoPoint>()
        val steps = ArrayList<RouteStep>()
        legs.forEachIndexed { legIndex, leg ->
            val offset = if (coordinates.isEmpty()) 0 else coordinates.size - 1
            val legPoints = if (coordinates.isEmpty()) leg.points else leg.points.drop(1)
            coordinates.addAll(legPoints)
            leg.steps.forEachIndexed { stepIndex, step ->
                val isLegEnd = step.maneuverType == "arrive"
                val isLastLeg = legIndex == legs.lastIndex
                if (step.maneuverType == "depart" && legIndex > 0) return@forEachIndexed
                steps.add(
                    step.copy(
                        index = steps.size,
                        maneuverType = if (isLegEnd && !isLastLeg) "waypoint" else step.maneuverType,
                        roadName = if (isLegEnd && isLastLeg) destinationName else step.roadName,
                        geometryStartIndex = step.geometryStartIndex + offset,
                    ),
                )
                if (stepIndex == 0) Unit
            }
        }
        return RouteResult(
            coordinates = coordinates,
            totalDistanceMeters = legs.sumOf { it.meters },
            totalDurationSeconds = legs.sumOf { it.seconds },
            steps = steps,
            destinationName = destinationName,
            summary = "",
            isOffline = true,
        )
    }

    companion object {
        const val ZOOM = 14
        const val MAX_LEG_METERS = 60_000.0
        private const val MAX_TILES = 260
        private const val SNAP_METERS = 400.0
        private const val OFF_ROAD_SPEED = 1.2 // m/s to reach the road from an off-road point
        private const val MIN_STEP_METERS = 25.0
        private const val LOOKAHEAD_NAME_METERS = 120.0
        private const val WIDE_SNAP_SLACK_METERS = 150.0
        private const val NOT_FOUND = "Percorso non trovato nelle mappe offline"
        private const val TURN_DEGREES = 35.0
        private const val BEARING_SPAN_METERS = 25.0
        private val LAYERS = setOf("transportation", "transportation_name")

        internal fun modifierFor(turn: Double): String {
            val side = if (turn > 0) "right" else "left"
            return when {
                abs(turn) < 55 -> "slight $side"
                abs(turn) < 135 -> side
                else -> "sharp $side"
            }
        }

        internal fun bearing(a: GeoPoint, b: GeoPoint): Double {
            val lat1 = Math.toRadians(a.lat)
            val lat2 = Math.toRadians(b.lat)
            val dLon = Math.toRadians(b.lon - a.lon)
            val y = kotlin.math.sin(dLon) * cos(lat2)
            val x = cos(lat1) * kotlin.math.sin(lat2) - kotlin.math.sin(lat1) * cos(lat2) * cos(dLon)
            return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
        }

        /** z14 tiles within a corridor (1.5-4 km wide each side) around the straight line. */
        internal fun corridorTiles(from: GeoPoint, to: GeoPoint): List<Pair<Int, Int>> {
            val buffer = (from.distanceTo(to) * 0.15).coerceIn(1_500.0, 4_000.0)
            val latPad = buffer / 111_320.0
            val lonPad = buffer / (111_320.0 * cos(Math.toRadians((from.lat + to.lat) / 2)).coerceAtLeast(0.1))
            val minX = tileX(min(from.lon, to.lon) - lonPad)
            val maxX = tileX(max(from.lon, to.lon) + lonPad)
            val minY = tileY(max(from.lat, to.lat) + latPad)
            val maxY = tileY(min(from.lat, to.lat) - latPad)
            val tileMeters = 40_075_016.0 * cos(Math.toRadians(from.lat)) / (1 shl ZOOM)
            val reach = buffer + tileMeters * 0.75
            val tiles = ArrayList<Pair<Int, Int>>()
            for (x in minX..maxX) for (y in minY..maxY) {
                val center = GeoPoint(tileLat(y + 0.5), tileLon(x + 0.5))
                if (distanceToSegment(center, from, to) <= reach) tiles.add(x to y)
            }
            return tiles.sortedBy { (x, y) -> distanceToSegment(GeoPoint(tileLat(y + 0.5), tileLon(x + 0.5)), from, to) }
                .take(MAX_TILES)
        }

        private fun tileX(lon: Double): Int = floor((lon + 180.0) / 360.0 * (1 shl ZOOM)).toInt()
        private fun tileY(lat: Double): Int {
            val rad = Math.toRadians(lat)
            return floor((1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) / 2.0 * (1 shl ZOOM)).toInt()
        }
        private fun tileLon(x: Double): Double = x / (1 shl ZOOM) * 360.0 - 180.0
        private fun tileLat(y: Double): Double = Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * y / (1 shl ZOOM)))))

        private fun distanceToSegment(p: GeoPoint, a: GeoPoint, b: GeoPoint): Double {
            val cosLat = cos(Math.toRadians(p.lat))
            val ax = (a.lon - p.lon) * 111_320.0 * cosLat
            val ay = (a.lat - p.lat) * 111_320.0
            val bx = (b.lon - p.lon) * 111_320.0 * cosLat
            val by = (b.lat - p.lat) * 111_320.0
            val dx = bx - ax
            val dy = by - ay
            val lengthSq = dx * dx + dy * dy
            val t = if (lengthSq > 0) (-(ax * dx + ay * dy) / lengthSq).coerceIn(0.0, 1.0) else 0.0
            val cx = ax + t * dx
            val cy = ay + t * dy
            return sqrt(cx * cx + cy * cy)
        }
    }
}

private class IntList {
    private var data = IntArray(256)
    var size = 0
        private set

    fun add(value: Int) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = value
    }

    operator fun get(index: Int): Int = data[index]
    fun toArray(): IntArray = data.copyOf(size)
}

private class DoubleList {
    private var data = DoubleArray(256)
    var size = 0
        private set

    fun add(value: Double) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = value
    }

    fun toArray(): DoubleArray = data.copyOf(size)
}
