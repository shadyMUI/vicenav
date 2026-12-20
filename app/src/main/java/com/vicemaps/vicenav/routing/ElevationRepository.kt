package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.net.ViceHttp
import com.vicemaps.vicenav.net.getText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.util.Locale

/**
 * Height profile of a route.
 *
 * @property samples elevations in meters at equally spaced points from start to end
 * @property ascentMeters total climb, ignoring wiggles under [ElevationRepository.HYSTERESIS_METERS]
 * @property descentMeters total descent, same filtering
 */
data class ElevationProfile(
    val samples: List<Double>,
    val ascentMeters: Double,
    val descentMeters: Double,
    val minMeters: Double,
    val maxMeters: Double,
)

/**
 * Route elevation from the free Open-Meteo elevation API (no key, up to [MAX_POINTS] points per
 * request), used for the walking and cycling climb summary.
 */
class ElevationRepository(
    private val client: OkHttpClient = ViceHttp.client,
    private val endpoint: HttpUrl = "https://api.open-meteo.com/v1/elevation".toHttpUrl(),
) {
    suspend fun profileFor(route: List<GeoPoint>): ElevationProfile? {
        if (route.size < 2) return null
        val points = sample(route, MAX_POINTS)
        val body = client.getText(buildUrl(points))
        return withContext(Dispatchers.Default) {
            val elevations = json.decodeFromString<ElevationAnswer>(body).elevation.filterNotNull()
            if (elevations.size < 2) null else summarize(elevations)
        }
    }

    internal fun buildUrl(points: List<GeoPoint>): HttpUrl = endpoint.newBuilder()
        .addQueryParameter("latitude", points.joinToString(",") { String.format(Locale.US, "%.5f", it.lat) })
        .addQueryParameter("longitude", points.joinToString(",") { String.format(Locale.US, "%.5f", it.lon) })
        .build()

    companion object {
        const val MAX_POINTS = 100
        const val HYSTERESIS_METERS = 3.0
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

        /** [count] points equally spaced along [route] (first and last included). */
        internal fun sample(route: List<GeoPoint>, count: Int): List<GeoPoint> {
            val cumulative = DoubleArray(route.size)
            for (i in 1 until route.size) cumulative[i] = cumulative[i - 1] + route[i - 1].distanceTo(route[i])
            val total = cumulative.last()
            if (total <= 0.0) return listOf(route.first(), route.last())
            val n = count.coerceAtLeast(2)
            var segment = 0
            return List(n) { k ->
                val target = total * k / (n - 1)
                while (segment < route.size - 2 && cumulative[segment + 1] < target) segment++
                val length = cumulative[segment + 1] - cumulative[segment]
                val t = if (length > 0) ((target - cumulative[segment]) / length).coerceIn(0.0, 1.0) else 0.0
                val a = route[segment]
                val b = route[segment + 1]
                GeoPoint(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
            }
        }

        /** Climb and descent counted only once a change exceeds [HYSTERESIS_METERS] (filters DEM noise). */
        internal fun summarize(elevations: List<Double>): ElevationProfile {
            var ascent = 0.0
            var descent = 0.0
            var reference = elevations.first()
            for (value in elevations.drop(1)) {
                val delta = value - reference
                if (delta >= HYSTERESIS_METERS) {
                    ascent += delta
                    reference = value
                } else if (delta <= -HYSTERESIS_METERS) {
                    descent -= delta
                    reference = value
                }
            }
            return ElevationProfile(
                samples = elevations,
                ascentMeters = ascent,
                descentMeters = descent,
                minMeters = elevations.min(),
                maxMeters = elevations.max(),
            )
        }
    }
}

@Serializable
private data class ElevationAnswer(val elevation: List<Double?> = emptyList())
