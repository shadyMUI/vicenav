package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.map.RouteGeometry
import com.vicemaps.vicenav.net.ViceHttp
import com.vicemaps.vicenav.net.postJson
import com.vicemaps.vicenav.routing.model.SpeedLimitSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Fetches OSM `maxspeed` limits along a car route using the free keyless FOSSGIS Valhalla
 * `trace_attributes` endpoint. Never substitutes inferred `edge.speed` for missing speed limits.
 *
 * The route is matched at full density in stretches of about [CHUNK_METERS], and every matched
 * edge is projected back onto the route, so positions are the ones guidance measures.
 */
class SpeedLimitRepository(
    private val client: OkHttpClient = ViceHttp.client,
    private val baseUrl: HttpUrl = "https://valhalla1.openstreetmap.de/".toHttpUrl(),
) {
    /**
     * Limits along [coordinates], sorted by distance. Stretches are fetched in order from the
     * start and [onPartial] receives everything known so far after each one. A failed stretch is
     * left without limits; the error is thrown only when all of them fail.
     */
    suspend fun fetchForRoute(
        coordinates: List<GeoPoint>,
        onPartial: suspend (List<SpeedLimitSegment>) -> Unit = {},
    ): List<SpeedLimitSegment> {
        if (coordinates.size < 2) return emptyList()
        val url = baseUrl.newBuilder().addPathSegment("trace_attributes").build()
        val geometry = withContext(Dispatchers.Default) { RouteGeometry(coordinates, closed = false) }
        val chunks = withContext(Dispatchers.Default) { chunksOf(coordinates, geometry) }
        val limits = ArrayList<SpeedLimitSegment>()
        var failure: Exception? = null
        var failures = 0
        for (chunk in chunks) {
            val found = try {
                val payload = withContext(Dispatchers.Default) { buildTraceRequestJson(chunk.points) }
                val body = client.postJson(url, payload)
                withContext(Dispatchers.Default) { parseTraceResponse(body, geometry, chunk) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failure = error
                failures++
                continue
            }
            if (found.isEmpty()) continue
            limits.addAll(found)
            onPartial(limits.toList())
        }
        failure?.let { if (failures == chunks.size) throw it }
        return limits
    }

    /** A stretch of the route sent in one request, between two distances along it. */
    internal class Chunk(val points: List<GeoPoint>, val fromMeters: Double, val toMeters: Double)

    /**
     * Splits the route at its own vertices, adding points on long straight segments because the
     * matcher breaks where two points are more than about 2 km apart.
     */
    internal fun chunksOf(coordinates: List<GeoPoint>, geometry: RouteGeometry): List<Chunk> {
        val chunks = ArrayList<Chunk>()
        var from = 0.0
        var points = arrayListOf(coordinates.first())
        for (i in 1..coordinates.lastIndex) {
            val a = coordinates[i - 1]
            val b = coordinates[i]
            val along = geometry.metersAt(i)
            val pieces = ceil((along - geometry.metersAt(i - 1)) / MAX_POINT_GAP_METERS).toInt()
            for (k in 1 until pieces) {
                val t = k.toDouble() / pieces
                points.add(GeoPoint(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t))
            }
            points.add(b)
            if (along - from >= CHUNK_METERS || points.size >= CHUNK_POINTS || i == coordinates.lastIndex) {
                chunks.add(Chunk(points, from, along))
                from = along
                points = arrayListOf(b)
            }
        }
        return chunks
    }

    internal fun buildTraceRequestJson(coordinates: List<GeoPoint>): String =
        buildJsonObject {
            putJsonArray("shape") {
                coordinates.forEach { point ->
                    addJsonObject {
                        put("lat", point.lat)
                        put("lon", point.lon)
                    }
                }
            }
            put("costing", "auto")
            put("shape_match", "map_snap")
            putJsonObject("filters") {
                putJsonArray("attributes") {
                    add("edge.speed_limit")
                    add("edge.begin_shape_index")
                    add("edge.end_shape_index")
                    add("shape")
                }
                put("action", "include")
            }
        }.toString()

    /**
     * Speed limits of a matched trace. With [route] and [chunk] each edge is placed on the route
     * and dropped when it does not lie on it; without them distances are along the matched shape.
     */
    internal fun parseTraceResponse(
        body: String,
        route: RouteGeometry? = null,
        chunk: Chunk? = null,
    ): List<SpeedLimitSegment> {
        val response = json.decodeFromString<ValhallaTraceResponse>(body)
        val shape = ValhallaParser.decodePolyline6(response.shape)
        if (shape.size < 2 || response.edges.isEmpty()) return emptyList()

        val cumulative = DoubleArray(shape.size)
        for (i in 1 until shape.size) {
            cumulative[i] = cumulative[i - 1] + shape[i - 1].distanceTo(shape[i])
        }

        // The last shape vertex found on the route tells where to look for the next one.
        var knownShape = 0.0
        var knownAlong = chunk?.fromMeters ?: 0.0
        fun onRoute(index: Int): Double? {
            if (route == null) return cumulative[index]
            val point = shape[index]
            val projection = route.project(point.lat, point.lon, knownAlong + cumulative[index] - knownShape)
            if (projection.offsetMeters > MAX_ROUTE_OFFSET_METERS) return null
            val along = projection.alongMeters
            if (chunk != null &&
                (along < chunk.fromMeters - MAX_ROUTE_OFFSET_METERS || along > chunk.toMeters + MAX_ROUTE_OFFSET_METERS)
            ) {
                return null
            }
            knownShape = cumulative[index]
            knownAlong = along
            return along
        }

        val merged = ArrayList<SpeedLimitSegment>()
        for (edge in response.edges) {
            // A number, or "unlimited" on roads without a limit.
            val limit = edge.speed_limit?.intOrNull ?: continue
            if (limit !in MIN_VALID_LIMIT_KMH..MAX_VALID_LIMIT_KMH) continue
            val startIdx = edge.begin_shape_index.coerceIn(0, cumulative.lastIndex)
            val endIdx = edge.end_shape_index.coerceIn(startIdx, cumulative.lastIndex)
            val fromMeters = onRoute(startIdx) ?: continue
            val toMeters = onRoute(endIdx) ?: continue
            if (toMeters <= fromMeters) continue
            // Another pass of the same road, or a different path between two points of the route.
            val edgeMeters = cumulative[endIdx] - cumulative[startIdx]
            if (abs(toMeters - fromMeters - edgeMeters) > maxOf(MAX_LENGTH_ERROR_METERS, edgeMeters * 0.2)) continue

            val previous = merged.lastOrNull()
            if (previous != null && previous.limitKmh == limit && fromMeters <= previous.toAlongMeters + MERGE_GAP_METERS) {
                merged[merged.lastIndex] = previous.copy(toAlongMeters = maxOf(previous.toAlongMeters, toMeters))
            } else {
                merged += SpeedLimitSegment(
                    fromAlongMeters = fromMeters,
                    toAlongMeters = toMeters,
                    limitKmh = limit,
                )
            }
        }
        return merged
    }

    companion object {
        internal const val CHUNK_METERS = 50_000.0
        internal const val CHUNK_POINTS = 3_000
        internal const val MAX_POINT_GAP_METERS = 500.0
        private const val MAX_ROUTE_OFFSET_METERS = 30.0
        private const val MAX_LENGTH_ERROR_METERS = 60.0
        private const val MERGE_GAP_METERS = 5.0
        private const val MIN_VALID_LIMIT_KMH = 10
        private const val MAX_VALID_LIMIT_KMH = 150

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            isLenient = true
        }

        /** Returns the posted speed limit covering [alongMeters], or `null` if unknown. */
        fun limitAt(segments: List<SpeedLimitSegment>, alongMeters: Double): Int? {
            if (segments.isEmpty()) return null
            return segments.firstOrNull { alongMeters >= it.fromAlongMeters && alongMeters <= it.toAlongMeters }
                ?.limitKmh
        }
    }
}

@Serializable
internal data class ValhallaTraceResponse(
    val shape: String = "",
    val edges: List<ValhallaTraceEdge> = emptyList(),
)

@Serializable
internal data class ValhallaTraceEdge(
    val speed_limit: JsonPrimitive? = null,
    val begin_shape_index: Int = 0,
    val end_shape_index: Int = 0,
)
