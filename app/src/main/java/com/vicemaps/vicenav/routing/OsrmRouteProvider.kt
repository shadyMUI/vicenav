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

/**
 * [RouteProvider] backed by the public OSRM demo server (car profile, full GeoJSON + steps).
 * Optional [waypoints] are inserted between start and destination in order; `alternatives=true`
 * asks OSRM for alternative routes when the demo server can compute them.
 */
class OsrmRouteProvider(
    private val client: OkHttpClient = ViceHttp.client,
    private val baseUrl: HttpUrl = "https://router.project-osrm.org/".toHttpUrl(),
) : RouteProvider {
    override suspend fun route(
        start: GeoPoint,
        destination: GeoPoint,
        destinationName: String,
        waypoints: List<GeoPoint>,
    ): RouteResult = routes(start, destination, destinationName, waypoints).first()

    override suspend fun routes(
        start: GeoPoint,
        destination: GeoPoint,
        destinationName: String,
        waypoints: List<GeoPoint>,
    ): List<RouteResult> {
        val body = try {
            client.getText(buildUrl(start, destination, waypoints))
        } catch (error: HttpStatusException) {
            if (error.code == 400) throw RoutingException("Nessun percorso stradale trovato") else throw error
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
    ): HttpUrl {
        val points = buildList {
            add(start)
            addAll(waypoints)
            add(destination)
        }
        val coordinates = points.joinToString(";") { point ->
            String.format(Locale.US, "%.6f,%.6f", point.lon, point.lat)
        }
        return baseUrl.newBuilder()
            .addPathSegments("route/v1/driving")
            .addPathSegment(coordinates)
            .addQueryParameter("overview", "full")
            .addQueryParameter("geometries", "geojson")
            .addQueryParameter("steps", "true")
            .addQueryParameter("alternatives", "true")
            .build()
    }
}
