package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.routing.model.RouteResult

/** The routing service answered, but without a usable route (e.g. no road connection). */
class RoutingException(message: String) : Exception(message)

/**
 * Computes routes for a [TravelMode] (car, public transport, foot or bike).
 * Implementations must be main-safe.
 */
interface RouteProvider {
    suspend fun route(
        start: GeoPoint,
        destination: GeoPoint,
        destinationName: String = "",
        waypoints: List<GeoPoint> = emptyList(),
        mode: TravelMode = TravelMode.CAR,
        startBearingDeg: Double? = null,
    ): RouteResult

    /**
     * Returns up to a few alternative routes (best first) for the same request. Providers that
     * cannot compute alternatives fall back to a single route.
     */
    suspend fun routes(
        start: GeoPoint,
        destination: GeoPoint,
        destinationName: String = "",
        waypoints: List<GeoPoint> = emptyList(),
        mode: TravelMode = TravelMode.CAR,
        startBearingDeg: Double? = null,
    ): List<RouteResult> = listOf(route(start, destination, destinationName, waypoints, mode, startBearingDeg))
}
