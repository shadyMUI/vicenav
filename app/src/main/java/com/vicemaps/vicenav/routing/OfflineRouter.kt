package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.map.MvtLayer
import com.vicemaps.vicenav.map.MvtReader
import com.vicemaps.vicenav.routing.model.RouteResult
import com.vicemaps.vicenav.routing.model.RouteStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.PriorityQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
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
 * Classes are the OpenMapTiles `transportation.class` values; `subclass` tells stairs, footways
 * and pedestrian areas apart inside the class `path`.
 */
internal object OfflineRoadProfile {
    private val CLASSES =
        listOf("motorway", "trunk", "primary", "secondary", "tertiary", "minor", "service", "track", "path")

    /** Road class and ramp flag in one number, equal only for the same class and flag. */
    fun kindOf(roadClass: String, ramp: Boolean): Int = CLASSES.indexOf(roadClass) * 2 + if (ramp) 1 else 0

    fun isRamp(kind: Int): Boolean = kind and 1 == 1

    /** Motorway or trunk road, ramps included. */
    fun isMajor(kind: Int): Boolean = kind shr 1 in 0..1

    fun speedKmh(
        mode: TravelMode,
        roadClass: String,
        ramp: Boolean,
        footAllowed: Boolean,
        bikeAllowed: Boolean,
        subclass: String? = null,
        bikeDesignated: Boolean = false,
    ): Double? =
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
                "path" -> when {
                    !bikeAllowed -> null
                    subclass == "steps" || subclass == "corridor" || subclass == "platform" -> null
                    // Pushing the bike, unless cycling is explicitly allowed.
                    (subclass == "footway" || subclass == "pedestrian") && !bikeDesignated -> 5.0
                    else -> 14.0
                }
                else -> null
            }
            TravelMode.FOOT -> when (roadClass) {
                "motorway", "trunk" -> null
                "primary", "secondary", "tertiary", "minor", "service", "track" -> 4.8
                "path" -> when {
                    !footAllowed -> null
                    subclass == "steps" -> 2.5
                    else -> 4.8
                }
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
 * builder adds a node wherever two roads on the same level cross and joins road ends lying on
 * another road (within ~1.7 m); bridges and tunnels are never joined to what they cross. Roads cut
 * at a tile border are stitched to their continuation in the neighbouring tile.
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
    private val edgeKind = IntList() // OfflineRoadProfile.kindOf
    private val edgeRaised = IntList() // 1 on bridges and in tunnels
    private val names = ArrayList<String>().apply { add("") }
    private val nameIds = HashMap<String, Int>().apply { put("", 0) }
    private val pairNames = HashMap<Long, Int>()
    private val vertexNames = HashMap<Long, Int>()
    private val borderNodes = HashMap<Long, MutableList<BorderNode>>()
    private var currentTile = 0L
    private val scale = (TILE_UNITS shl zoom).toDouble()

    /** [dx], [dy]: direction before clipping and rounding. */
    private class Segment(
        val ax: Int, val ay: Int, val bx: Int, val by: Int,
        val dx: Double, val dy: Double,
        val level: Int, val crossable: Boolean,
        val seconds: Double, val oneway: Int, val kind: Int,
    ) {
        val splits = ArrayList<Long>(0)
    }

    /** End of [segment] on a border of [tile], [along] units from the origin of that border's axis. */
    private class BorderNode(val node: Int, val along: Int, val tile: Long, val segment: Segment)

    /** Adds the roads of tile [x],[y]; [names] (optional) labels them. */
    fun addTile(x: Int, y: Int, transportation: MvtLayer?, names: MvtLayer?) {
        names?.let { addNames(x, y, it) }
        val layer = transportation ?: return
        val factor = TILE_UNITS.toDouble() / layer.extent
        val originX = x * TILE_UNITS
        val originY = y * TILE_UNITS
        currentTile = key(x, y)
        val segments = ArrayList<Segment>()
        val lineEnds = HashMap<Long, MutableSet<Int>>() // end -> levels of the lines ending there
        for (feature in layer.features) {
            if (feature.type != 2) continue
            val roadClass = feature.string("class") ?: continue
            if (feature.string("access") == "no") continue
            val ramp = feature.int("ramp") == 1
            val bicycle = feature.string("bicycle")
            val speed = OfflineRoadProfile.speedKmh(
                mode = mode,
                roadClass = roadClass,
                ramp = ramp,
                footAllowed = feature.string("foot") != "no",
                bikeAllowed = bicycle != "no",
                subclass = feature.string("subclass"),
                bikeDesignated = bicycle == "yes" || bicycle == "designated",
            ) ?: continue
            val kind = OfflineRoadProfile.kindOf(roadClass, ramp)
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
                            dx = (part[2 * i + 2] - part[2 * i]) * factor,
                            dy = (part[2 * i + 3] - part[2 * i + 1]) * factor,
                            level = level, crossable = crossable,
                            seconds = meters / (speed / 3.6), oneway = oneway, kind = kind,
                        ),
                    )
                }
                for (i in intArrayOf(0, count - 1)) {
                    val end = key(originX + (part[2 * i] * factor).roundToInt(), originY + (part[2 * i + 1] * factor).roundToInt())
                    lineEnds.getOrPut(end) { HashSet(2) }.add(level)
                }
            }
        }
        repairJunctions(segments, lineEnds)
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

    /**
     * Splits segments at same-level crossings and where the vertex of another road lies on them.
     * [lineEnds] are joined within the tolerance, also to a bridge or tunnel when a line on that
     * same level ends there; other vertices only when exactly on a road of the same level.
     */
    private fun repairJunctions(segments: List<Segment>, lineEnds: Map<Long, Set<Int>>) {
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
        val visited = HashMap<Long, Int>()
        fun joinVertex(x: Int, y: Int, owner: Segment) {
            val vertex = key(x, y)
            val endLevels = lineEnds[vertex]
            if (endLevels == null && !owner.crossable) return
            val visit = if (endLevels != null) 0 else owner.level
            if (visited.put(vertex, visit) == visit) return
            val reach = JOIN_TOLERANCE_UNITS.toInt()
            for (cx in floorDiv(x - reach)..floorDiv(x + reach)) for (cy in floorDiv(y - reach)..floorDiv(y + reach)) {
                for (index in grid[cellKey(cx, cy)].orEmpty()) {
                    val s = segments[index]
                    if ((s.ax == x && s.ay == y) || (s.bx == x && s.by == y)) continue
                    val allowed = if (endLevels != null) {
                        s.crossable || s.level in endLevels
                    } else {
                        s.crossable && s.level == owner.level
                    }
                    if (!allowed) continue
                    if (isNear(x, y, s, if (endLevels != null) JOIN_TOLERANCE_UNITS else ON_ROAD_TOLERANCE_UNITS)) {
                        s.splits.add(vertex)
                    }
                }
            }
        }
        for (s in segments) {
            joinVertex(s.ax, s.ay, s)
            joinVertex(s.bx, s.by, s)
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
            val from = nodeFor(px, py, s, isEnd = i == 0)
            val to = nodeFor(qx, qy, s, isEnd = i == points.size - 2)
            if (from == to) continue
            val meters = metersBetween(px, py, qx, qy)
            edgeFrom.add(from)
            edgeTo.add(to)
            edgeMeters.add(meters)
            edgeSeconds.add(s.seconds * meters / total)
            edgeOneway.add(s.oneway)
            edgeName.add(nameId)
            edgeKind.add(s.kind)
            edgeRaised.add(if (s.crossable) 0 else 1)
        }
    }

    /** Node at a global point; the ends of [s] on a tile border join their continuation across it. */
    private fun nodeFor(x: Int, y: Int, s: Segment, isEnd: Boolean): Int {
        val onVertical = isEnd && x % TILE_UNITS == 0
        val onHorizontal = isEnd && y % TILE_UNITS == 0
        val node = nodeIndex[key(x, y)]
            ?: (if (onVertical) acrossBorder(true, x, y, s) else null)
            ?: (if (onHorizontal) acrossBorder(false, y, x, s) else null)
            ?: nodeX.size.also { id ->
                nodeX.add(x)
                nodeY.add(y)
                nodeIndex[key(x, y)] = id
            }
        if (onVertical) addBorderNode(true, x, y, node, s)
        if (onHorizontal) addBorderNode(false, y, x, node, s)
        return node
    }

    private fun addBorderNode(vertical: Boolean, line: Int, along: Int, node: Int, s: Segment) {
        borderNodes.getOrPut(borderCell(vertical, line, floorDiv(along))) { ArrayList() }
            .add(BorderNode(node, along, currentTile, s))
    }

    /**
     * Nearest border node of another tile that continues [s]. Each tile cuts and rounds its own
     * copy of a road, so at shallow angles the two cuts end some units apart along the border.
     */
    private fun acrossBorder(vertical: Boolean, line: Int, along: Int, s: Segment): Int? {
        var node: Int? = null
        var nearest = BORDER_REACH_UNITS + 1
        for (cell in floorDiv(along - BORDER_REACH_UNITS)..floorDiv(along + BORDER_REACH_UNITS)) {
            for (candidate in borderNodes[borderCell(vertical, line, cell)].orEmpty()) {
                val distance = abs(candidate.along - along)
                if (candidate.tile == currentTile || distance >= nearest) continue
                if (!continues(candidate.segment, s, close = distance <= 1)) continue
                node = candidate.node
                nearest = distance
            }
        }
        return node
    }

    /** Whether [a] and [b] can be the same road: never against a one-way; class and bearing unless [close]. */
    private fun continues(a: Segment, b: Segment, close: Boolean): Boolean {
        val lengths = sqrt((a.dx * a.dx + a.dy * a.dy) * (b.dx * b.dx + b.dy * b.dy))
        if (lengths == 0.0) return close
        var cosine = (a.dx * b.dx + a.dy * b.dy) / lengths
        val directed = a.oneway != 0 && b.oneway != 0
        if (directed && a.oneway != b.oneway) cosine = -cosine
        if (!directed) cosine = abs(cosine)
        if (close) return cosine > 0.0 || !directed
        return a.kind == b.kind && (a.oneway == 0) == (b.oneway == 0) && cosine >= SAME_BEARING_COSINE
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
            edgeFrom.toArray(), edgeTo.toArray(), edgeOneway.toArray(), edgeKind.toArray(),
            edgeRaised.toArray(),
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

    private fun isNear(ex: Int, ey: Int, s: Segment, tolerance: Double): Boolean {
        val dx = (s.bx - s.ax).toDouble()
        val dy = (s.by - s.ay).toDouble()
        val lengthSq = dx * dx + dy * dy
        if (lengthSq == 0.0) return false
        val t = ((ex - s.ax) * dx + (ey - s.ay) * dy) / lengthSq
        if (t <= 0.0 || t >= 1.0) return false
        val px = s.ax + t * dx - ex
        val py = s.ay + t * dy - ey
        return px * px + py * py <= tolerance * tolerance
    }

    companion object {
        const val TILE_UNITS = 4096
        private const val CELL_UNITS = 64
        private const val JOIN_TOLERANCE_UNITS = 4.0
        private const val ON_ROAD_TOLERANCE_UNITS = 1.0
        private const val BORDER_REACH_UNITS = 8
        private const val SAME_BEARING_COSINE = 0.94 // about 20 degrees

        fun key(x: Int, y: Int): Long = (x.toLong() shl 32) or (y.toLong() and 0xffffffffL)
        private fun pairKey(a: Long, b: Long): Long = (min(a, b) * 31) xor max(a, b)
        private fun cellKey(cx: Int, cy: Int): Long = (cx.toLong() shl 32) or (cy.toLong() and 0xffffffffL)
        private fun borderCell(vertical: Boolean, line: Int, cell: Int): Long =
            cellKey(line / TILE_UNITS * 2 + (if (vertical) 0 else 1), cell)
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
    private val edgeKind: IntArray = IntArray(0),
    private val edgeRaised: IntArray = IntArray(0),
) {
    val size: Int get() = lat.size

    /** Connected component of each node, ignoring one-ways. */
    private val components: IntArray by lazy {
        val parent = IntArray(size) { it }
        fun root(node: Int): Int {
            var n = node
            while (parent[n] != n) {
                parent[n] = parent[parent[n]]
                n = parent[n]
            }
            return n
        }
        for (e in edgeFrom.indices) {
            val a = root(edgeFrom[e])
            val b = root(edgeTo[e])
            if (a != b) parent[max(a, b)] = min(a, b)
        }
        IntArray(size) { root(it) }
    }

    /** Id of the connected piece of road network that [edge] belongs to. */
    fun component(edge: Int): Int = components[edgeFrom[edge]]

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
    fun snap(point: GeoPoint, maxMeters: Double, count: Int = 4, slackMeters: Double = SNAP_SLACK_METERS): List<Snap> =
        nearest(snapsWithin(point, maxMeters), count, slackMeters)

    /**
     * Like [snap], for each connected component with a road within [maxMeters]. Bridges and tunnels
     * count only when they are the closest road; then the others must be within [slackMeters] of it,
     * because from up there a road farther away cannot be reached.
     */
    fun snapByComponent(point: GeoPoint, maxMeters: Double, count: Int, slackMeters: Double): Map<Int, List<Snap>> {
        val all = snapsWithin(point, maxMeters)
        val closest = all.minByOrNull { it.meters } ?: return emptyMap()
        val reach = if (isRaised(closest.edge)) closest.meters + slackMeters else maxMeters
        return all.filter { it.meters <= reach && (!isRaised(it.edge) || it.meters <= closest.meters + SNAP_SLACK_METERS) }
            .groupBy { component(it.edge) }
            .mapValues { (_, snaps) -> nearest(snaps, count, slackMeters) }
    }

    private fun nearest(snaps: List<Snap>, count: Int, slackMeters: Double): List<Snap> {
        val best = snaps.minOfOrNull { it.meters } ?: return emptyList()
        return snaps.filter { it.meters <= best + slackMeters }.sortedBy { it.meters }.take(count)
    }

    private fun snapsWithin(point: GeoPoint, maxMeters: Double): List<Snap> {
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
        return snaps
    }

    fun point(node: Int) = GeoPoint(lat[node], lon[node])

    /**
     * Edges that can be taken out of [node] besides [inEdge] and [outEdge], skipping duplicates
     * of those two (the same road can appear twice in the tiles).
     */
    fun otherExits(node: Int, inEdge: Int, outEdge: Int): List<Int> {
        val back = otherEnd(inEdge, node)
        val ahead = otherEnd(outEdge, node)
        val exits = ArrayList<Int>(2)
        for (slot in offsets[node] until offsets[node + 1]) {
            val edge = viaEdge[slot]
            if (edge != inEdge && edge != outEdge && targets[slot] != back && targets[slot] != ahead) exits.add(edge)
        }
        return exits
    }

    /** Point reached after about [meters] leaving [node] by [edge], as far as the road does not split. */
    fun pointAlong(node: Int, edge: Int, meters: Double): GeoPoint {
        var via = edge
        var at = otherEnd(edge, node)
        var walked = edgeMeters[edge]
        while (walked < meters && degree[at] == 2) {
            val slot = (offsets[at] until offsets[at + 1]).firstOrNull { viaEdge[it] != via } ?: break
            via = viaEdge[slot]
            at = targets[slot]
            walked += edgeMeters[via]
        }
        return point(at)
    }

    private fun otherEnd(edge: Int, node: Int): Int = if (edgeFrom[edge] == node) edgeTo[edge] else edgeFrom[edge]

    class Path(val nodes: IntArray, val edges: IntArray, val seconds: Double)

    /** A* from any of [sources] to any of [targets] (each with an access cost in seconds). */
    fun shortestPath(sources: Map<Int, Double>, targets: Map<Int, Double>, maxSpeedKmh: Double): Path? {
        if (sources.isEmpty() || targets.isEmpty()) return null
        val goal = targets.keys.first().let(::point)
        // The estimate must hold for the target nearest to a node, not only for this one.
        val spread = targets.keys.maxOf { point(it).distanceTo(goal) }
        val maxSpeed = maxSpeedKmh / 3.6
        fun estimate(node: Int): Double = max(0.0, point(node).distanceTo(goal) - spread) / maxSpeed
        val best = DoubleArray(size) { Double.MAX_VALUE }
        val prevNode = IntArray(size) { -1 }
        val prevEdge = IntArray(size) { -1 }
        val queue = PriorityQueue<DoubleArray>(compareBy { it[0] })
        for ((node, cost) in sources) {
            best[node] = cost
            queue.add(doubleArrayOf(cost + estimate(node), node.toDouble(), cost))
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
                    queue.add(doubleArrayOf(nextCost + estimate(next), next.toDouble(), nextCost))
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
    fun edgeKind(edge: Int): Int = edgeKind.getOrElse(edge) { 0 }

    /** On a bridge or in a tunnel: it cannot be left or entered halfway. */
    fun isRaised(edge: Int): Boolean = edgeRaised.getOrElse(edge) { 0 } == 1
}

/**
 * Turn-by-turn routing without network on the roads of the map tiles already on the phone
 * (areas seen on the map or downloaded as offline maps). Each leg loads the z14 tiles of a
 * corridor around the straight line, builds a [RoadGraph] and runs A*; maneuvers are generated
 * at junctions where the road turns, divides or changes name. Approximate: no turn restrictions and no
 * live speeds. Used only when the online routers cannot be reached.
 *
 * @param fetchTile reads a tile, from the network when it is not on the phone
 * @param cachedTile reads a tile only from the phone. When given, all tiles are first looked for
 *   there and the network is tried only for the missing ones, for at most [networkBudgetMillis]
 *   per route and until [MAX_NETWORK_FAILURES] requests in a row fail
 */
class OfflineRouter(
    private val fetchTile: suspend (z: Int, x: Int, y: Int) -> ByteArray?,
    private val cachedTile: (suspend (z: Int, x: Int, y: Int) -> ByteArray?)? = null,
    private val networkBudgetMillis: Long = 5_000L,
) {
    private val gate = Semaphore(PARALLEL_TILES)

    internal class LoadedTile(val x: Int, val y: Int, val layers: Map<String, MvtLayer>)

    /** What is left of the network allowance of one route, shared by its legs. */
    internal class NetworkBudget(var millis: Long) {
        val failures = AtomicInteger()
    }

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
        val budget = NetworkBudget(networkBudgetMillis)
        val legs = stops.zipWithNext().map { (from, to) -> routeLeg(from, to, mode, budget) }
        return withContext(Dispatchers.Default) { assemble(legs, destinationName) }
    }

    internal class Leg(val points: List<GeoPoint>, val steps: List<RouteStep>, val meters: Double, val seconds: Double)

    private suspend fun routeLeg(from: GeoPoint, to: GeoPoint, mode: TravelMode, budget: NetworkBudget): Leg {
        val straight = from.distanceTo(to)
        if (straight > MAX_LEG_METERS) {
            throw OfflineRoutingException("Senza connessione si possono calcolare percorsi fino a 60 km")
        }
        val loaded = loadTiles(corridorTiles(from, to), budget)
        if (loaded.isEmpty()) throw OfflineRoutingException("Mappa di questa zona non disponibile offline")
        return withContext(Dispatchers.Default) {
            val builder = RoadGraphBuilder(mode, ZOOM)
            for (tile in loaded) {
                builder.addTile(tile.x, tile.y, tile.layers["transportation"], tile.layers["transportation_name"])
            }
            legOn(builder.build(), from, to, mode)
        }
    }

    /** Tiles that can be read, in the order of [tiles]. */
    internal suspend fun loadTiles(tiles: List<Pair<Int, Int>>, budget: NetworkBudget): List<LoadedTile> {
        val read = cachedTile ?: fetchTile
        val found = coroutineScope {
            tiles.map { (x, y) -> async { gate.withPermit { readTile(read, x, y) } } }.awaitAll()
        }
        if (cachedTile == null) return found.filterNotNull()
        val missing = tiles.filterIndexed { index, _ -> found[index] == null }
        val downloaded = downloadTiles(missing, budget)
        return tiles.mapIndexedNotNull { index, tile -> found[index] ?: downloaded[tile] }
    }

    private suspend fun downloadTiles(tiles: List<Pair<Int, Int>>, budget: NetworkBudget): Map<Pair<Int, Int>, LoadedTile> {
        if (tiles.isEmpty() || budget.millis <= 0L || budget.failures.get() >= MAX_NETWORK_FAILURES) return emptyMap()
        val loaded = ConcurrentHashMap<Pair<Int, Int>, LoadedTile>()
        val slots = Semaphore(PARALLEL_TILES)
        val started = System.nanoTime()
        // Not a child of the caller: a blocking request that ignores cancellation must not keep
        // the route waiting after the budget is over.
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            withTimeoutOrNull(budget.millis) {
                tiles.map { tile ->
                    scope.launch {
                        slots.withPermit {
                            if (budget.failures.get() < MAX_NETWORK_FAILURES) {
                                val result = readTile(fetchTile, tile.first, tile.second)
                                if (result == null) {
                                    budget.failures.incrementAndGet()
                                } else {
                                    loaded[tile] = result
                                    budget.failures.set(0)
                                }
                            }
                        }
                    }
                }.joinAll()
            }
        } finally {
            scope.cancel()
            budget.millis -= (System.nanoTime() - started) / 1_000_000L
        }
        return HashMap(loaded)
    }

    private suspend fun readTile(read: suspend (Int, Int, Int) -> ByteArray?, x: Int, y: Int): LoadedTile? {
        val bytes = try {
            read(ZOOM, x, y)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return null
        return withContext(Dispatchers.Default) {
            runCatching { LoadedTile(x, y, MvtReader.read(bytes, LAYERS)) }.getOrNull()
        }
    }

    internal fun legOn(graph: RoadGraph, from: GeoPoint, to: GeoPoint, mode: TravelMode): Leg {
        val startSnaps = graph.snap(from, SNAP_METERS)
        val endSnaps = graph.snap(to, SNAP_METERS)
        if (startSnaps.isEmpty()) throw OfflineRoutingException("Nessuna strada vicino alla partenza nelle mappe offline")
        if (endSnaps.isEmpty()) throw OfflineRoutingException("Nessuna strada vicino alla destinazione nelle mappe offline")
        val connected = startSnaps.any { a -> endSnaps.any { b -> graph.component(a.edge) == graph.component(b.edge) } }
        val leg = if (connected) legBetween(graph, from, to, mode, startSnaps, endSnaps) else null
        return leg ?: wideLegOn(graph, from, to, mode) ?: throw OfflineRoutingException(NOT_FOUND)
    }

    /**
     * The closest road pieces may belong to an isolated fragment (a courtyard, a private car
     * park...): tries every piece of network that passes near both the start and the end.
     */
    private fun wideLegOn(graph: RoadGraph, from: GeoPoint, to: GeoPoint, mode: TravelMode): Leg? {
        val starts = graph.snapByComponent(from, SNAP_METERS, WIDE_SNAP_COUNT, WIDE_SNAP_SLACK_METERS)
        val ends = graph.snapByComponent(to, SNAP_METERS, WIDE_SNAP_COUNT, WIDE_SNAP_SLACK_METERS)
        val shared = starts.keys.filter { it in ends }
        return legBetween(
            graph, from, to, mode,
            shared.flatMap { starts.getValue(it) },
            shared.flatMap { ends.getValue(it) },
        )
    }

    /** Fastest leg between any of [startSnaps] and any of [endSnaps], `null` when there is none. */
    private fun legBetween(
        graph: RoadGraph,
        from: GeoPoint,
        to: GeoPoint,
        mode: TravelMode,
        startSnaps: List<RoadGraph.Snap>,
        endSnaps: List<RoadGraph.Snap>,
    ): Leg? {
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
                    intArrayOf(-1, a.edge, -1),
                    intArrayOf(-1, -1, -1, -1),
                )
            }
        }
        if (path == null) return null

        val (startSnap, startEdgeSeconds) = entry.getValue(path.nodes.first())
        val (endSnap, endEdgeSeconds) = exit.getValue(path.nodes.last())
        val points = ArrayList<GeoPoint>()
        val seconds = ArrayList<Double>()
        val names = ArrayList<String>()
        val edges = ArrayList<Int>()
        val nodes = ArrayList<Int>()
        points.add(from); nodes.add(-1)
        seconds.add(startSnap.meters / OFF_ROAD_SPEED); names.add(graph.edgeName(startSnap.edge)); edges.add(-1)
        points.add(startSnap.point); nodes.add(-1)
        seconds.add(startEdgeSeconds); names.add(graph.edgeName(startSnap.edge)); edges.add(startSnap.edge)
        path.nodes.forEachIndexed { k, node ->
            points.add(graph.point(node)); nodes.add(node)
            if (k < path.edges.size) {
                val edge = path.edges[k]
                seconds.add(graph.edgeSeconds(edge)); names.add(graph.edgeName(edge)); edges.add(edge)
            }
        }
        seconds.add(endEdgeSeconds); names.add(graph.edgeName(endSnap.edge)); edges.add(endSnap.edge)
        points.add(endSnap.point); nodes.add(-1)
        seconds.add(endSnap.meters / OFF_ROAD_SPEED); names.add(""); edges.add(-1)
        points.add(to); nodes.add(-1)
        return polylineLeg(graph, points, seconds, names, edges.toIntArray(), nodes.toIntArray())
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
     * Turns a polyline into a leg: [segmentSeconds] / [segmentNames] / [segmentEdges] describe the
     * segment leaving each point (edge -1 off the road); [pointNodes] is the graph node of each
     * point, or -1. The first and last segments are the way from the start to the road and from
     * the road to the end. Zero-length segments are dropped; maneuvers are placed at junctions only.
     */
    private fun polylineLeg(
        graph: RoadGraph,
        rawPoints: List<GeoPoint>,
        segmentSeconds: List<Double>,
        segmentNames: List<String>,
        segmentEdges: IntArray,
        pointNodes: IntArray,
    ): Leg {
        val points = ArrayList<GeoPoint>()
        val seconds = ArrayList<Double>()
        val names = ArrayList<String>()
        val edges = ArrayList<Int>()
        val nodes = ArrayList<Int>()
        var firstRoad = 0
        var lastRoad = 0
        for (i in rawPoints.indices) {
            if (points.isNotEmpty() && points.last().distanceTo(rawPoints[i]) < 0.05) {
                // Same spot: merge, keeping the junction and the time of both segments.
                if (pointNodes[i] >= 0) nodes[nodes.lastIndex] = pointNodes[i]
                if (i < segmentSeconds.size) {
                    seconds[seconds.lastIndex] = seconds.last() + segmentSeconds[i]
                    names[names.lastIndex] = segmentNames[i]
                    edges[edges.lastIndex] = segmentEdges[i]
                }
            } else {
                points.add(rawPoints[i])
                nodes.add(pointNodes[i])
                if (i < segmentSeconds.size) {
                    seconds.add(segmentSeconds[i])
                    names.add(segmentNames[i])
                    edges.add(segmentEdges[i])
                }
            }
            if (i == 1) firstRoad = points.lastIndex
            if (i == rawPoints.lastIndex - 1) lastRoad = points.lastIndex
        }
        if (points.size < 2) points.add(rawPoints.last())
        while (seconds.size < points.size - 1) { seconds.add(0.0); names.add(""); edges.add(-1) }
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
        // Only between the two points where the route touches the road: the lines from the start
        // and to the end are not roads, so they make no turn.
        for (i in firstRoad + 1 until lastRoad) {
            names.getOrNull(i - 1)?.takeIf { it.isNotEmpty() }?.let { currentRoad = it }
            val node = nodes[i]
            if (node < 0 || graph.degree[node] < 3) continue
            if (cumulative.last() - cumulative[i] < MIN_STEP_METERS) continue
            val inBearing = bearing(points[spanBefore(cumulative, i, firstRoad)], points[i])
            val outBearing = bearing(points[i], points[spanAfter(cumulative, i, lastRoad)])
            val turn = angleBetween(inBearing, outBearing)
            val nameOut = roadAhead(i)
            val previous = maneuvers.last()
            val tooClose = cumulative[i] - cumulative[previous.pointIndex] < MIN_STEP_METERS
            val split = splitManeuver(
                graph, node, edges[i - 1], edges[i], inBearing, outBearing,
                keepsName = nameOut.isNotEmpty() && nameOut == currentRoad,
            )
            when {
                split != null -> {
                    val maneuver = Maneuver(i, split.first, split.second)
                    if (tooClose && previous.type == "new name") {
                        maneuvers[maneuvers.lastIndex] = maneuver
                    } else if (!tooClose || previous.type == "depart") {
                        maneuvers.add(maneuver)
                    }
                    if (nameOut.isNotEmpty()) currentRoad = nameOut
                }
                abs(turn) >= TURN_DEGREES -> {
                    if (tooClose && previous.type == "turn") {
                        // Two bends at one complex junction: one maneuver with the overall turn.
                        val before = previous.pointIndex
                        val overall = angleBetween(
                            bearing(points[spanBefore(cumulative, before, firstRoad)], points[before]),
                            outBearing,
                        )
                        maneuvers[maneuvers.lastIndex] = if (abs(overall) >= TURN_DEGREES) {
                            previous.copy(modifier = modifierFor(overall))
                        } else {
                            Maneuver(previous.pointIndex, "new name", "straight")
                        }
                    } else if (tooClose && previous.type == "new name") {
                        maneuvers[maneuvers.lastIndex] = Maneuver(i, "turn", modifierFor(turn))
                    } else {
                        maneuvers.add(Maneuver(i, "turn", modifierFor(turn)))
                    }
                    if (nameOut.isNotEmpty()) currentRoad = nameOut
                }
                nameOut.isNotEmpty() && nameOut != currentRoad && !tooClose -> {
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

    /**
     * Maneuver type and modifier where the road divides at a shallow angle, `null` when there is
     * nothing to say: "off ramp" when [outEdge] is a ramp left from a road that is not, "fork" when
     * another road of the same class leaves within [FORK_DEGREES] and the route does not simply
     * keep its road. Passing an exit without taking it gives nothing.
     */
    private fun splitManeuver(
        graph: RoadGraph,
        node: Int,
        inEdge: Int,
        outEdge: Int,
        inBearing: Double,
        outBearing: Double,
        keepsName: Boolean,
    ): Pair<String, String>? {
        if (inEdge < 0 || outEdge < 0) return null
        val exits = graph.otherExits(node, inEdge, outEdge)
        if (exits.isEmpty()) return null
        val here = graph.point(node)
        fun bearingOf(edge: Int) = bearing(here, graph.pointAlong(node, edge, BEARING_SPAN_METERS))
        val inKind = graph.edgeKind(inEdge)
        val outKind = graph.edgeKind(outEdge)
        val turn = angleBetween(inBearing, outBearing)
        // A sharp turn from an ordinary road into a ramp is better told as a turn.
        val sharp = abs(turn) >= TURN_DEGREES
        if (OfflineRoadProfile.isRamp(outKind) && !OfflineRoadProfile.isRamp(inKind)) {
            if (sharp && !OfflineRoadProfile.isMajor(inKind)) return null
            val main = exits.map(::bearingOf).minByOrNull { abs(angleBetween(inBearing, it)) } ?: inBearing
            return "off ramp" to if (angleBetween(main, outBearing) >= 0) "slight right" else "slight left"
        }
        if (sharp || keepsName) return null
        val rivals = exits.filter { graph.edgeKind(it) == outKind }.map(::bearingOf)
            .filter { abs(angleBetween(it, outBearing)) in MIN_FORK_DEGREES..FORK_DEGREES }
        if (rivals.isEmpty()) return null
        // Straight on while the others clearly bend away: no choice to explain, except on ramps.
        val obvious = abs(turn) <= STRAIGHT_DEGREES && rivals.all { abs(angleBetween(inBearing, it)) >= 2 * STRAIGHT_DEGREES }
        if (obvious && !OfflineRoadProfile.isRamp(outKind)) return null
        val sides = rivals.map { angleBetween(it, outBearing) }
        return "fork" to when {
            sides.all { it > 0 } -> "slight right"
            sides.all { it < 0 } -> "slight left"
            else -> "straight"
        }
    }

    /** Point ~25 m before [i], not before [first]: from there the road's bearing is measured. */
    private fun spanBefore(cumulative: DoubleArray, i: Int, first: Int): Int {
        var before = i - 1
        while (before > first && cumulative[i] - cumulative[before] < BEARING_SPAN_METERS) before--
        return before
    }

    /** Point ~25 m after [i], not after [last]. */
    private fun spanAfter(cumulative: DoubleArray, i: Int, last: Int): Int {
        var after = i + 1
        while (after < last && cumulative[after] - cumulative[i] < BEARING_SPAN_METERS) after++
        return after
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
                if (step.maneuverType == "depart" && legIndex > 0) {
                    // The stop itself stands for the way to the next maneuver.
                    steps.lastOrNull()?.let { stop ->
                        steps[steps.lastIndex] = stop.copy(
                            distanceMeters = stop.distanceMeters + step.distanceMeters,
                            durationSeconds = stop.durationSeconds + step.durationSeconds,
                        )
                    }
                    return@forEachIndexed
                }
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
        private const val WIDE_SNAP_COUNT = 16
        private const val PARALLEL_TILES = 4
        internal const val MAX_NETWORK_FAILURES = 3
        private const val NOT_FOUND = "Percorso non trovato nelle mappe offline"
        private const val TURN_DEGREES = 35.0
        private const val BEARING_SPAN_METERS = 25.0
        private const val FORK_DEGREES = 35.0
        private const val MIN_FORK_DEGREES = 2.0
        private const val STRAIGHT_DEGREES = 10.0
        private val LAYERS = setOf("transportation", "transportation_name")

        internal fun modifierFor(turn: Double): String {
            val side = if (turn > 0) "right" else "left"
            return when {
                abs(turn) < 55 -> "slight $side"
                abs(turn) < 135 -> side
                else -> "sharp $side"
            }
        }

        /** Signed turn from bearing [from] to bearing [to] in degrees (positive = right). */
        private fun angleBetween(from: Double, to: Double): Double {
            var delta = to - from
            while (delta > 180) delta -= 360
            while (delta <= -180) delta += 360
            return delta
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
