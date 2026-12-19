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
import java.util.concurrent.TimeUnit

/**
 * [RouteProvider] for public transport backed by Transitous (MOTIS 2, free and keyless).
 * Intermediate stops are not supported.
 */
class TransitRouteProvider(
    private val client: OkHttpClient = ViceHttp.client.newBuilder()
        .callTimeout(25, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
    private val baseUrl: HttpUrl = "https://api.transitous.org/".toHttpUrl(),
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
        if (waypoints.isNotEmpty()) throw RoutingException(NO_STOPS_MESSAGE)
        val body = try {
            client.getText(buildUrl(start, destination))
        } catch (error: HttpStatusException) {
            if (error.code == 400 || error.code == 404) throw RoutingException(NO_ROUTE_MESSAGE) else throw error
        }
        return withContext(Dispatchers.Default) {
            TransitousParser.parseAll(
                body = body,
                destinationName = destinationName,
                destinationLocation = destination,
            )
        }
    }

    internal fun buildUrl(
        start: GeoPoint,
        destination: GeoPoint,
    ): HttpUrl {
        val from = String.format(Locale.US, "%.6f,%.6f", start.lat, start.lon)
        val to = String.format(Locale.US, "%.6f,%.6f", destination.lat, destination.lon)
        return baseUrl.newBuilder()
            .addPathSegments("api/v1/plan")
            .addQueryParameter("fromPlace", from)
            .addQueryParameter("toPlace", to)
            .addQueryParameter("numItineraries", "3")
            .addQueryParameter("detailedTransfers", "false")
            .build()
    }

    companion object {
        const val NO_STOPS_MESSAGE = "I mezzi pubblici non prevedono tappe intermedie"
        const val NO_ROUTE_MESSAGE = "Nessun mezzo pubblico trovato"
    }
}
