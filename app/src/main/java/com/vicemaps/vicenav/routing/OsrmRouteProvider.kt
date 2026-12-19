package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.net.HttpStatusException
import com.vicemaps.vicenav.net.ViceHttp
import com.vicemaps.vicenav.net.getText
import com.vicemaps.vicenav.routing.model.RouteResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.util.Locale
import kotlin.math.roundToInt

/**
 * [RouteProvider] backed by public OSRM servers (full GeoJSON + steps).
 *
 * The OSRM demo server is used for cars, while the FOSSGIS routing service provides real
 * foot and bike profiles (`routing.openstreetmap.de/routed-foot`, `routed-bike`); the demo
 * server ignores the profile and returns the car route for every path.
 * Optional [waypoints] are inserted between start and destination in order; `alternatives=true`
 * asks OSRM for alternative routes when the server can compute them.
 */
class OsrmRouteProvider(
    private val client: OkHttpClient = ViceHttp.client,
    private val baseUrl: HttpUrl = "https://router.project-osrm.org/".toHttpUrl(),
    private val fossgisBaseUrl: HttpUrl = "https://routing.openstreetmap.de/".toHttpUrl(),
) : RouteProvider {
    override suspend fun route(
        start: GeoPoint,
        destination: GeoPoint,
        destinationName: String,
        waypoints: List<GeoPoint>,
        mode: TravelMode,
        startBearingDeg: Double?,
    ): RouteResult = routes(start, destination, destinationName, waypoints, mode, startBearingDeg).first()

    override suspend fun routes(
        start: GeoPoint,
        destination: GeoPoint,
        destinationName: String,
        waypoints: List<GeoPoint>,
        mode: TravelMode,
        startBearingDeg: Double?,
    ): List<RouteResult> {
        val body = try {
            client.getText(buildUrl(start, destination, waypoints, mode, startBearingDeg))
        } catch (error: HttpStatusException) {
            if (error.code == 400) throw RoutingException("Nessun percorso trovato") else throw error
        }
        return withContext(Dispatchers.Default) {
            OsrmParser.parseAll(
                body = body,
                destinationName = destinationName,
                destinationLocation = destination,
            )
        }
    }

    internal fun buildUrl(
        start: GeoPoint,
        destination: GeoPoint,
        waypoints: List<GeoPoint> = emptyList(),
        mode: TravelMode = TravelMode.CAR,
        startBearingDeg: Double? = null,
    ): HttpUrl {
        val points = buildList {
            add(start)
            addAll(waypoints)
            add(destination)
        }
        val coordinates = points.joinToString(";") { point ->
            String.format(Locale.US, "%.6f,%.6f", point.lon, point.lat)
        }
        val profile = mode.osrmProfile.ifEmpty { TravelMode.CAR.osrmProfile }
        val base = if (mode == TravelMode.FOOT || mode == TravelMode.BIKE) fossgisBaseUrl else baseUrl
        val path = when (mode) {
            TravelMode.FOOT -> "routed-foot/route/v1/foot"
            TravelMode.BIKE -> "routed-bike/route/v1/bike"
            else -> "route/v1/$profile"
        }
        return base.newBuilder()
            .addPathSegments(path)
            .addPathSegment(coordinates)
            .addQueryParameter("overview", "full")
            .addQueryParameter("geometries", "geojson")
            .addQueryParameter("steps", "true")
            .addQueryParameter("alternatives", "true")
            .apply {
                val bearing = startBearingDeg?.takeIf { it.isFinite() }?.let(::normalizeBearing)
                if (bearing != null) {
                    val entries = List(points.size) { index ->
                        if (index == 0) "$bearing,$START_BEARING_TOLERANCE_DEG" else ""
                    }
                    addQueryParameter("bearings", entries.joinToString(";"))
                }
            }
            .build()
    }

    private companion object {
        const val START_BEARING_TOLERANCE_DEG = 45

        fun normalizeBearing(deg: Double): Int =
            (((deg % 360.0) + 360.0) % 360.0).roundToInt() % 360
    }
}
