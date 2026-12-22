package com.vicemaps.vicenav.map

import com.vicemaps.vicenav.core.model.GeoPoint
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Route polyline with metric helpers for drawing the "route ahead" line and tracking progress:
 * projecting the vehicle onto the route and cutting slices.
 *
 * A [closed] route is a loop (first point == last point) and slices wrap around its end; an open
 * route (e.g. an OSRM result) clamps to its start and destination.
 *
 * Distances use a local equirectangular approximation, which is accurate to well under a meter
 * at city scale.
 */
class RouteGeometry(points: List<GeoPoint>, val closed: Boolean) {
    private val nodes: List<GeoPoint> = points
    private val cumulative: DoubleArray
    private val metersPerDegLat = METERS_PER_DEG
    private val metersPerDegLon: Double

    val totalLengthMeters: Double
    val start: GeoPoint get() = nodes.first()
    val end: GeoPoint get() = nodes.last()

    /** Distance along the route of its vertex [index]. */
    fun metersAt(index: Int): Double = cumulative[index]

    init {
        require(points.size >= 2) { "A route needs at least two points" }
        val meanLat = points.sumOf { it.lat } / points.size
        metersPerDegLon = METERS_PER_DEG * cos(Math.toRadians(meanLat))
        cumulative = DoubleArray(points.size)
        for (index in 1 until points.size) {
            cumulative[index] = cumulative[index - 1] + distance(points[index - 1], points[index])
        }
        totalLengthMeters = cumulative.last()
    }

    /** Result of [project]: distance along the route and lateral offset from it, in meters. */
    data class Projection(val alongMeters: Double, val offsetMeters: Double)

    /**
     * Point of the route closest to [lat]/[lon]. With a [hintMeters] (previous progress) the
     * search first looks just behind/ahead of it, so routes that pass the same street twice do not
     * make the progress jump; it falls back to the whole route when the vehicle is far from that
     * window.
     */
    fun project(lat: Double, lon: Double, hintMeters: Double? = null): Projection {
        if (hintMeters != null && !closed) {
            val local = projectWithin(lat, lon, hintMeters - HINT_BEHIND_METERS, hintMeters + HINT_AHEAD_METERS)
            if (local != null && local.offsetMeters <= HINT_MAX_OFFSET_METERS) return local
        }
        return projectWithin(lat, lon, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY)
            ?: Projection(0.0, distance(GeoPoint(lat, lon), nodes.first()))
    }

    private fun projectWithin(lat: Double, lon: Double, from: Double, to: Double): Projection? {
        var bestDistanceSq = Double.MAX_VALUE
        var bestAlong = Double.NaN
        for (index in firstSegmentEndingFrom(from) until nodes.size - 1) {
            if (cumulative[index] > to) break
            val a = nodes[index]
            val b = nodes[index + 1]
            val abx = (b.lon - a.lon) * metersPerDegLon
            val aby = (b.lat - a.lat) * metersPerDegLat
            val apx = (lon - a.lon) * metersPerDegLon
            val apy = (lat - a.lat) * metersPerDegLat
            val lengthSq = abx * abx + aby * aby
            val t = if (lengthSq > 0.0) ((apx * abx + apy * aby) / lengthSq).coerceIn(0.0, 1.0) else 0.0
            val dx = apx - abx * t
            val dy = apy - aby * t
            val distanceSq = dx * dx + dy * dy
            if (distanceSq < bestDistanceSq) {
                bestDistanceSq = distanceSq
                bestAlong = cumulative[index] + t * (cumulative[index + 1] - cumulative[index])
            }
        }
        return if (bestAlong.isNaN()) null else Projection(bestAlong, sqrt(bestDistanceSq))
    }

    /** First segment whose end is at [meters] or beyond (past the last one when all end before). */
    private fun firstSegmentEndingFrom(meters: Double): Int {
        var low = 1
        var high = nodes.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (cumulative[middle] < meters) low = middle + 1 else high = middle
        }
        return low - 1
    }

    /** Point at [meters] along the route (wrapping on loops, clamped on open routes). */
    fun pointAt(meters: Double): GeoPoint {
        val wrapped = normalize(meters)
        var index = 0
        while (index < nodes.size - 2 && cumulative[index + 1] < wrapped) index++
        val segmentLength = cumulative[index + 1] - cumulative[index]
        val t = if (segmentLength > 0.0) ((wrapped - cumulative[index]) / segmentLength).coerceIn(0.0, 1.0) else 0.0
        val a = nodes[index]
        val b = nodes[index + 1]
        return GeoPoint(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
    }

    /**
     * Polyline from [fromMeters] to [fromMeters] + [lengthMeters]. Loops follow the route across
     * their end; open routes are clamped to `[0, totalLengthMeters]`.
     */
    fun slice(fromMeters: Double, lengthMeters: Double): List<GeoPoint> {
        if (!closed) {
            val start = fromMeters.coerceIn(0.0, totalLengthMeters)
            val end = (fromMeters + lengthMeters).coerceIn(start, totalLengthMeters)
            val result = ArrayList<GeoPoint>()
            result += pointAt(start)
            for (index in 1 until nodes.size - 1) {
                if (cumulative[index] > start && cumulative[index] < end) result += nodes[index]
            }
            result += pointAt(end)
            return result
        }

        val length = lengthMeters.coerceIn(0.0, totalLengthMeters)
        val start = normalize(fromMeters)
        val result = ArrayList<GeoPoint>()
        result += pointAt(start)

        var lapOffset = 0.0
        var index = 1
        val end = start + length
        // Walk the vertices (unrolled over at most two laps) strictly between start and end.
        while (true) {
            if (index >= nodes.size) {
                index = 1
                lapOffset += totalLengthMeters
            }
            val along = cumulative[index] + lapOffset
            if (along >= end) break
            if (along > start) result += nodes[index]
            index++
        }
        result += pointAt(end)
        return result
    }

    private fun normalize(meters: Double): Double {
        if (!closed) return meters.coerceIn(0.0, totalLengthMeters)
        val mod = meters % totalLengthMeters
        return if (mod < 0.0) mod + totalLengthMeters else mod
    }

    private fun distance(a: GeoPoint, b: GeoPoint): Double {
        val dx = (b.lon - a.lon) * metersPerDegLon
        val dy = (b.lat - a.lat) * metersPerDegLat
        return sqrt(dx * dx + dy * dy)
    }

    private companion object {
        const val METERS_PER_DEG = 111_320.0
        const val HINT_BEHIND_METERS = 40.0
        const val HINT_AHEAD_METERS = 300.0
        const val HINT_MAX_OFFSET_METERS = 40.0
    }
}
