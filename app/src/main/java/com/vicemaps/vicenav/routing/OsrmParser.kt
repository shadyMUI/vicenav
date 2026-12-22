package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.routing.model.LaneInfo
import com.vicemaps.vicenav.routing.model.RouteResult
import com.vicemaps.vicenav.routing.model.RouteStep
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.cos

/**
 * Parses OSRM `route` answers requested with `overview=full&geometries=geojson&steps=true`.
 * All optional fields are decoded defensively so missing names, refs, exits or lanes never crash.
 */
object OsrmParser {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    /** Returns the first route; throws [RoutingException] when OSRM reports no usable route. */
    fun parse(
        body: String,
        destinationName: String = "",
        destinationLocation: GeoPoint? = null,
    ): RouteResult = parseAll(body, destinationName, destinationLocation).first()

    /**
     * Returns every usable route in the OSRM answer (alternatives included when requested),
     * best first. Throws [RoutingException] when the answer carries no usable route.
     */
    fun parseAll(
        body: String,
        destinationName: String = "",
        destinationLocation: GeoPoint? = null,
    ): List<RouteResult> {
        val response = json.decodeFromString<OsrmResponse>(body)
        if (response.code != "Ok") {
            throw RoutingException(response.message ?: "OSRM: ${response.code}")
        }
        if (response.routes.isEmpty()) throw RoutingException("OSRM: no route")

        val routes = response.routes.mapNotNull { route -> mapRoute(route, destinationName, destinationLocation) }
        if (routes.isEmpty()) throw RoutingException("OSRM: empty geometry")
        return routes
    }

    private fun mapRoute(
        route: OsrmRoute,
        destinationName: String,
        destinationLocation: GeoPoint?,
    ): RouteResult? {
        val coordinates = route.geometry.coordinates
            .filter { it.size >= 2 }
            .map { GeoPoint(lat = it[1], lon = it[0]) }
        if (coordinates.size < 2) return null

        // Every non-final leg ends with an "arrive" step at an intermediate waypoint: label it
        // "waypoint" so banners and TTS announce a stop instead of the final destination.
        val rawSteps = buildList {
            route.legs.forEachIndexed { legIndex, leg ->
                val isLastLeg = legIndex == route.legs.lastIndex
                leg.steps.forEachIndexed { stepIndex, step ->
                    val isLegArrival = stepIndex == leg.steps.lastIndex && step.maneuver?.type == "arrive"
                    if (!isLastLeg && isLegArrival) {
                        add(step.copy(maneuver = step.maneuver?.copy(type = "waypoint")))
                    } else {
                        add(step)
                    }
                }
            }
        }
        val steps = mapStepsToGeometry(rawSteps, coordinates)

        return RouteResult(
            coordinates = coordinates,
            totalDistanceMeters = route.distance,
            totalDurationSeconds = route.duration,
            steps = steps,
            destinationName = destinationName,
            destinationLocation = destinationLocation ?: coordinates.last(),
        )
    }

    /**
     * Maps each OSRM step to the nearest monotonic index along [coordinates], so distance to
     * upcoming maneuvers is measured along the actual road polyline even on loops or overlaps.
     */
    private fun mapStepsToGeometry(
        rawSteps: List<OsrmStep>,
        coordinates: List<GeoPoint>,
    ): List<RouteStep> {
        if (rawSteps.isEmpty()) return emptyList()
        val meanLat = coordinates.sumOf { it.lat } / coordinates.size
        val cosLat = cos(Math.toRadians(meanLat))
        var cursorIndex = 0
        val lastCoordIndex = coordinates.lastIndex

        return rawSteps.mapIndexed { index, step ->
            val loc = step.maneuver?.location
                ?.takeIf { it.size >= 2 }
                ?.let { GeoPoint(lat = it[1], lon = it[0]) }
                ?: coordinates[cursorIndex.coerceIn(0, lastCoordIndex)]

            val maneuverType = step.maneuver?.type?.trim().orEmpty().ifEmpty { "continue" }
            val startIndex = when {
                index == 0 -> 0
                maneuverType == "arrive" && index == rawSteps.lastIndex -> lastCoordIndex
                else -> findClosestForwardIndex(coordinates, loc, cursorIndex, cosLat)
            }
            cursorIndex = startIndex

            // OSRM attaches a maneuver's lane guidance to the first intersection of that step.
            val lanes = step.intersections
                .firstOrNull()
                ?.lanes
                ?.mapNotNull { lane ->
                    val indications = lane.indications.map { it.trim() }.filter { it.isNotEmpty() }
                    if (indications.isEmpty()) null else LaneInfo(indications = indications, valid = lane.valid)
                }
                .orEmpty()

            RouteStep(
                index = index,
                distanceMeters = step.distance.coerceAtLeast(0.0),
                durationSeconds = step.duration.coerceAtLeast(0.0),
                roadName = step.name.orEmpty().trim(),
                roadRef = step.ref.orEmpty().trim(),
                maneuverType = maneuverType,
                // On "depart" the modifier is the side of the road the start lies on, not a turn.
                maneuverModifier = step.maneuver?.modifier?.trim()?.ifEmpty { null }
                    ?.takeIf { maneuverType != "depart" },
                maneuverLocation = loc,
                roundaboutExit = step.maneuver?.exit,
                lanes = lanes,
                geometryStartIndex = startIndex,
                exitCode = step.exits.orEmpty().trim(),
                destinationSign = step.destinations.orEmpty().trim(),
            )
        }
    }

    private fun findClosestForwardIndex(
        coordinates: List<GeoPoint>,
        target: GeoPoint,
        fromIndex: Int,
        cosLat: Double,
    ): Int {
        var bestIndex = fromIndex.coerceIn(0, coordinates.lastIndex)
        var bestDistSq = Double.MAX_VALUE
        for (i in bestIndex..coordinates.lastIndex) {
            val pt = coordinates[i]
            val dx = (pt.lon - target.lon) * cosLat
            val dy = pt.lat - target.lat
            val dSq = dx * dx + dy * dy
            if (dSq < bestDistSq) {
                bestDistSq = dSq
                bestIndex = i
            }
        }
        return bestIndex
    }
}

@Serializable
internal data class OsrmResponse(
    val code: String = "",
    val message: String? = null,
    val routes: List<OsrmRoute> = emptyList(),
)

@Serializable
internal data class OsrmRoute(
    val geometry: OsrmGeometry = OsrmGeometry(),
    val distance: Double = 0.0,
    val duration: Double = 0.0,
    val legs: List<OsrmLeg> = emptyList(),
)

@Serializable
internal data class OsrmLeg(
    val steps: List<OsrmStep> = emptyList(),
)

@Serializable
internal data class OsrmStep(
    val distance: Double = 0.0,
    val duration: Double = 0.0,
    val name: String? = null,
    val ref: String? = null,
    val exits: String? = null,
    val destinations: String? = null,
    val maneuver: OsrmManeuver? = null,
    val intersections: List<OsrmIntersection> = emptyList(),
)

@Serializable
internal data class OsrmManeuver(
    val type: String? = null,
    val modifier: String? = null,
    val location: List<Double> = emptyList(),
    val exit: Int? = null,
)

@Serializable
internal data class OsrmIntersection(
    val lanes: List<OsrmLane> = emptyList(),
)

@Serializable
internal data class OsrmLane(
    val indications: List<String> = emptyList(),
    val valid: Boolean = false,
)

@Serializable
internal data class OsrmGeometry(
    val coordinates: List<List<Double>> = emptyList(),
)
