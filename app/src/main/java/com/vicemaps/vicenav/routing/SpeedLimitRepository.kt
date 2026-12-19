package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.net.ViceHttp
import com.vicemaps.vicenav.net.postJson
import com.vicemaps.vicenav.routing.model.SpeedLimitSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import kotlin.math.roundToInt

/**
 * Fetches OSM `maxspeed` limits along a car route using the free keyless FOSSGIS Valhalla
 * `trace_attributes` endpoint. Never substitutes inferred `edge.speed` for missing speed limits.
 */
class SpeedLimitRepository(
    private val client: OkHttpClient = ViceHttp.client,
    private val baseUrl: HttpUrl = "https://valhalla1.openstreetmap.de/".toHttpUrl(),
) {
    suspend fun fetchForRoute(coordinates: List<GeoPoint>): List<SpeedLimitSegment> {
        if (coordinates.size < 2) return emptyList()
        val payload = buildTraceRequestJson(coordinates)
        val url = baseUrl.newBuilder().addPathSegment("trace_attributes").build()
        val body = client.postJson(url, payload)
        return withContext(Dispatchers.Default) { parseTraceResponse(body) }
    }

    internal fun buildTraceRequestJson(coordinates: List<GeoPoint>): String {
        val sampled = downsample(coordinates, MAX_TRACE_POINTS)
        return buildJsonObject {
            putJsonArray("shape") {
                sampled.forEach { point ->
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
    }

    internal fun parseTraceResponse(body: String): List<SpeedLimitSegment> {
        val response = json.decodeFromString<ValhallaTraceResponse>(body)
        val shape = ValhallaParser.decodePolyline6(response.shape)
        if (shape.size < 2 || response.edges.isEmpty()) return emptyList()

        val cumulative = DoubleArray(shape.size)
        for (i in 1 until shape.size) {
            cumulative[i] = cumulative[i - 1] + shape[i - 1].distanceTo(shape[i])
        }

        val merged = ArrayList<SpeedLimitSegment>()
        for (edge in response.edges) {
            val limit = edge.speed_limit ?: continue
            if (limit !in MIN_VALID_LIMIT_KMH..MAX_VALID_LIMIT_KMH) continue
            val startIdx = edge.begin_shape_index.coerceIn(0, cumulative.lastIndex)
            val endIdx = edge.end_shape_index.coerceIn(startIdx, cumulative.lastIndex)
            val fromMeters = cumulative[startIdx]
            val toMeters = cumulative[endIdx]
            if (toMeters <= fromMeters) continue

            val previous = merged.lastOrNull()
            if (previous != null && previous.limitKmh == limit && fromMeters <= previous.toAlongMeters + 1.0) {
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

    private fun downsample(points: List<GeoPoint>, maxCount: Int): List<GeoPoint> {
        if (points.size <= maxCount) return points
        val result = ArrayList<GeoPoint>(maxCount)
        val last = points.lastIndex
        for (i in 0 until maxCount) {
            val index = ((i.toDouble() / (maxCount - 1)) * last).roundToInt().coerceIn(0, last)
            if (result.isEmpty() || result.last() != points[index]) {
                result += points[index]
            }
        }
        if (result.last() != points.last()) {
            result[result.lastIndex] = points.last()
        }
        return result
    }

    companion object {
        const val MAX_TRACE_POINTS = 100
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
    val speed_limit: Int? = null,
    val begin_shape_index: Int = 0,
    val end_shape_index: Int = 0,
)
