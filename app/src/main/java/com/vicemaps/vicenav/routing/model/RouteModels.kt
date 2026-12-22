package com.vicemaps.vicenav.routing.model

import com.vicemaps.vicenav.core.model.GeoPoint

/**
 * Single lane indicator parsed from an OSRM intersection.
 *
 * @property indications arrow directions allowed in this lane (e.g. "left", "straight", "slight right")
 * @property valid true when this lane is recommended for the upcoming maneuver
 */
data class LaneInfo(
    val indications: List<String>,
    val valid: Boolean,
)

/**
 * Speed limit segment measured along a route polyline (from Valhalla/OSM `maxspeed`).
 */
data class SpeedLimitSegment(
    val fromAlongMeters: Double,
    val toAlongMeters: Double,
    val limitKmh: Int,
)

/**
 * Single turn-by-turn maneuver step parsed from OSRM `legs[].steps[]`.
 */
data class RouteStep(
    val index: Int,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val roadName: String,
    val roadRef: String,
    val maneuverType: String,
    val maneuverModifier: String?,
    val maneuverLocation: GeoPoint,
    val roundaboutExit: Int?,
    val lanes: List<LaneInfo>,
    val geometryStartIndex: Int,
    /** Transit vehicle headsign (destination sign) for "transit" steps, else empty. */
    val headsign: String = "",
    /** Highway exit number/code when available (e.g. "4", "12A"). */
    val exitCode: String = "",
    /** Highway signpost destinations text when available. */
    val destinationSign: String = "",
    /** Number of stops ridden during a "transit" step (intermediate stops + alight stop). */
    val transitStopsCount: Int = 0,
    /** Name of the stop where the user gets off for a "transit" step. */
    val transitAlightStop: String = "",
) {
    /** Display road label: street name, falling back to route reference (e.g. "SR 907"). */
    val displayRoad: String
        get() = roadName.ifBlank { roadRef }.trim()
}

/**
 * Complete driving route returned by a [com.vicemaps.vicenav.routing.RouteProvider].
 */
data class RouteResult(
    val coordinates: List<GeoPoint>,
    val totalDistanceMeters: Double,
    val totalDurationSeconds: Double,
    val steps: List<RouteStep> = emptyList(),
    val destinationName: String = "",
    val destinationLocation: GeoPoint = coordinates.last(),
    /** Short line summary for transit routes (e.g. "M1 → 14"), empty for other modes. */
    val summary: String = "",
    /** Real scheduled arrival timestamp (epoch millis) for transit itineraries. */
    val arrivalEpochMillis: Long? = null,
    /** Speed limit segments along the route polyline (populated asynchronously for car routes). */
    val speedLimits: List<SpeedLimitSegment> = emptyList(),
    /** True when computed on the phone from the offline map tiles (approximate, no network). */
    val isOffline: Boolean = false,
    /** Real scheduled departure timestamp (epoch millis) for transit itineraries. */
    val departureEpochMillis: Long? = null,
) {
    /**
     * Seconds left at [nowMillis]: up to the scheduled arrival when there is one, so waits at the
     * stops count down too, otherwise the [estimated] value from the remaining steps.
     */
    fun remainingSeconds(nowMillis: Long, estimated: Double): Double =
        arrivalEpochMillis?.let { (it - nowMillis).coerceAtLeast(0L) / 1000.0 } ?: estimated
}
