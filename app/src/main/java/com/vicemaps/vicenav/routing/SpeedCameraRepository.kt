package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.map.RouteGeometry
import com.vicemaps.vicenav.net.ViceHttp
import com.vicemaps.vicenav.net.getText
import com.vicemaps.vicenav.search.NominatimClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException

/**
 * A fixed speed camera (OSM `highway=speed_camera`) aligned to a route.
 *
 * @property alongMeters distance from the route start to the camera
 * @property maxSpeedKmh enforced limit when mapped (`maxspeed` tag)
 */
data class SpeedCamera(
    val location: GeoPoint,
    val maxSpeedKmh: Int? = null,
    val alongMeters: Double = 0.0,
)

/**
 * Finds the speed cameras along a route from OpenStreetMap through Nominatim, free and without a
 * key. The route is covered with boxes of about [CHUNK_METERS] of road; each box is one bounded
 * `[highway=speed_camera]` search (shared one-request-per-second throttle), cached for the
 * session. Only cameras within [MAX_OFFSET_METERS] of the route line are kept.
 */
class SpeedCameraRepository(
    private val client: OkHttpClient = ViceHttp.client,
    private val endpoint: HttpUrl = "https://nominatim.openstreetmap.org/search".toHttpUrl(),
) {
    private val boxCache = ConcurrentHashMap<String, List<SpeedCamera>>()

    /**
     * Cameras along [route], nearest first. The boxes are fetched from the start of the route and
     * [onPartial] receives all the cameras known so far each time a box adds some, so the first
     * kilometres are covered at once instead of after the whole route has been fetched.
     */
    suspend fun camerasAlong(
        route: List<GeoPoint>,
        onPartial: suspend (List<SpeedCamera>) -> Unit = {},
    ): List<SpeedCamera> {
        if (route.size < 2) return emptyList()
        val geometry = withContext(Dispatchers.Default) { RouteGeometry(route, closed = false) }
        val seen = HashSet<GeoPoint>()
        var aligned = emptyList<SpeedCamera>()
        for (box in boxesFor(route)) {
            val key = box.cacheKey()
            val cameras = boxCache[key] ?: try {
                val body = NominatimClient.throttled { client.getText(buildUrl(box)) }
                withContext(Dispatchers.Default) { parse(body) }.also { boxCache[key] = it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                continue
            }
            val fresh = cameras.filter { seen.add(it.location) }
            if (fresh.isEmpty()) continue
            val added = withContext(Dispatchers.Default) { align(fresh, geometry) }
            if (added.isEmpty()) continue
            aligned = (aligned + added).sortedBy { it.alongMeters }
            onPartial(aligned)
        }
        return aligned
    }

    internal fun buildUrl(box: Box): HttpUrl = endpoint.newBuilder()
        .addQueryParameter("q", "[highway=speed_camera]")
        .addQueryParameter("format", "jsonv2")
        .addQueryParameter("extratags", "1")
        .addQueryParameter("limit", "40")
        .addQueryParameter("bounded", "1")
        // Unnamed cameras on the same road share their display name: keep them all.
        .addQueryParameter("dedupe", "0")
        .addQueryParameter(
            "viewbox",
            String.format(Locale.US, "%.5f,%.5f,%.5f,%.5f", box.minLon, box.maxLat, box.maxLon, box.minLat),
        )
        .build()

    data class Box(val minLat: Double, val minLon: Double, val maxLat: Double, val maxLon: Double) {
        fun cacheKey(): String = String.format(Locale.US, "%.3f,%.3f,%.3f,%.3f", minLat, minLon, maxLat, maxLon)
    }

    companion object {
        internal const val CHUNK_METERS = 8_000.0
        internal const val MAX_OFFSET_METERS = 35.0
        private const val BOX_MARGIN_DEG = 0.001 // ≈ 100 m
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; isLenient = true }

        /** Bounding boxes each covering about [CHUNK_METERS] of the route, consecutive boxes touching. */
        internal fun boxesFor(route: List<GeoPoint>): List<Box> {
            val boxes = mutableListOf<Box>()
            var chunk = mutableListOf(route.first())
            var length = 0.0
            for (i in 1 until route.size) {
                length += route[i - 1].distanceTo(route[i])
                chunk.add(route[i])
                if (length >= CHUNK_METERS || i == route.lastIndex) {
                    boxes.add(
                        Box(
                            minLat = chunk.minOf { it.lat } - BOX_MARGIN_DEG,
                            minLon = chunk.minOf { it.lon } - BOX_MARGIN_DEG,
                            maxLat = chunk.maxOf { it.lat } + BOX_MARGIN_DEG,
                            maxLon = chunk.maxOf { it.lon } + BOX_MARGIN_DEG,
                        ),
                    )
                    chunk = mutableListOf(route[i])
                    length = 0.0
                }
            }
            return boxes
        }

        internal fun parse(body: String): List<SpeedCamera> =
            json.decodeFromString<List<CameraPlace>>(body).mapNotNull { place ->
                if (place.type != null && place.type != "speed_camera") return@mapNotNull null
                val lat = place.lat?.toDoubleOrNull() ?: return@mapNotNull null
                val lon = place.lon?.toDoubleOrNull() ?: return@mapNotNull null
                SpeedCamera(GeoPoint(lat, lon), parseMaxSpeed(place.extratags?.get("maxspeed")))
            }

        /** "50" → 50, "50 mph" → 80, anything else → null. */
        internal fun parseMaxSpeed(raw: String?): Int? {
            val text = raw?.trim()?.lowercase(Locale.ROOT) ?: return null
            val number = Regex("^(\\d{1,3})").find(text)?.value?.toIntOrNull() ?: return null
            return if (text.contains("mph")) (number * 1.609).toInt() else number
        }

        /** Keeps cameras on the route and sets their distance along it, nearest first. */
        internal fun alignToRoute(cameras: List<SpeedCamera>, route: List<GeoPoint>): List<SpeedCamera> {
            if (cameras.isEmpty()) return emptyList()
            return align(cameras, RouteGeometry(route, closed = false))
        }

        private fun align(cameras: List<SpeedCamera>, geometry: RouteGeometry): List<SpeedCamera> =
            cameras.mapNotNull { camera ->
                val projection = geometry.project(camera.location.lat, camera.location.lon)
                if (projection.offsetMeters > MAX_OFFSET_METERS) null else camera.copy(alongMeters = projection.alongMeters)
            }.sortedBy { it.alongMeters }
    }
}

@Serializable
internal data class CameraPlace(
    val lat: String? = null,
    val lon: String? = null,
    val type: String? = null,
    @SerialName("extratags") val extratags: Map<String, String?>? = null,
)
