package com.vicemaps.vicenav.navigation

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.core.model.VehicleState
import com.vicemaps.vicenav.routing.model.LaneInfo
import com.vicemaps.vicenav.routing.model.RouteResult
import com.vicemaps.vicenav.routing.model.RouteStep
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Snapshot produced by [NavigationEngine.onLocationUpdate] on every vehicle fix.
 */
data class NavigationUpdate(
    val closestPointOnRoute: GeoPoint,
    val crossTrackDistanceMeters: Double,
    val alongMeters: Double,
    val remainingRouteCoordinates: List<GeoPoint>,
    val passedTailCoordinates: List<GeoPoint>,
    val currentStepIndex: Int,
    val currentStep: RouteStep,
    val nextStep: RouteStep?,
    val distanceBetweenCurrentAndNextStepMeters: Double?,
    val lanes: List<LaneInfo>,
    val approachDistanceMeters: Double,
    val distanceToNextManeuverMeters: Double,
    val remainingDistanceMeters: Double,
    val remainingDurationSeconds: Double,
    val arrived: Boolean,
    val rerouteRequired: Boolean,
    val backOnRoute: Boolean,
)

/**
 * Pure, UI-agnostic Turn-by-Turn navigation engine.
 *
 * Projects vehicle positions onto the active [RouteResult] polyline (searching forward first so
 * overlapping or looping routes never jump backwards), tracks step advancement, computes exact
 * along-route distances and ETA, detects sustained off-route deviations (> 40 m for >= 3 s with
 * an 8 s cooldown), tracks passed intermediate stops ([passedWaypointCount]), and detects
 * destination arrival (<= 40 m on the final step).
 */
class NavigationEngine(
    initialRoute: RouteResult,
    private val offRouteThresholdMeters: Double = DEFAULT_OFF_ROUTE_THRESHOLD_METERS,
    private val offRouteDurationMillis: Long = DEFAULT_OFF_ROUTE_DURATION_MILLIS,
    private val rerouteCooldownMillis: Long = DEFAULT_REROUTE_COOLDOWN_MILLIS,
    private val arrivalRadiusMeters: Double = DEFAULT_ARRIVAL_RADIUS_METERS,
    private val tailLengthMeters: Double = DEFAULT_TAIL_LENGTH_METERS,
) {
    private var route: RouteResult = initialRoute
    private var effectiveSteps: List<RouteStep> = emptyList()
    private var cumulativeMeters: DoubleArray = DoubleArray(0)
    private var metersPerDegLon: Double = METERS_PER_DEG
    private var totalLengthMeters: Double = 0.0

    private var lastSegmentIndex: Int = 0
    private var currentStepIndex: Int = 0
    private var approachedCurrentManeuver: Boolean = false
    private var hasArrived: Boolean = false

    private var offRouteSinceMillis: Long? = null
    private var cooldownUntilMillis: Long = 0L
    private var rerouteInFlight: Boolean = false
    private var consecutiveRerouteFailures: Int = 0

    /** Number of intermediate waypoint steps already passed on the current route. */
    var passedWaypointCount: Int = 0
        private set

    val activeRoute: RouteResult get() = route

    init {
        loadRoute(initialRoute, resetCooldown = true, nowMillis = 0L)
    }

    /** Replaces the active route (e.g. after a successful off-route reroute). */
    fun replaceRoute(newRoute: RouteResult, nowMillis: Long) {
        loadRoute(newRoute, resetCooldown = false, nowMillis = nowMillis)
        consecutiveRerouteFailures = 0
        cooldownUntilMillis = nowMillis + rerouteCooldownMillis
    }

    /** Marks a failed reroute attempt with exponential backoff before retrying. */
    fun onRerouteFailed(nowMillis: Long) {
        rerouteInFlight = false
        offRouteSinceMillis = null
        consecutiveRerouteFailures++
        val shift = (consecutiveRerouteFailures - 1).coerceIn(0, 3)
        val backoff = (rerouteCooldownMillis shl shift).coerceAtMost(MAX_REROUTE_COOLDOWN_MILLIS)
        cooldownUntilMillis = nowMillis + backoff
    }

    private fun loadRoute(newRoute: RouteResult, resetCooldown: Boolean, nowMillis: Long) {
        require(newRoute.coordinates.size >= 2) { "Route requires at least 2 coordinates" }
        route = newRoute
        val coords = newRoute.coordinates
        val meanLat = coords.sumOf { it.lat } / coords.size
        metersPerDegLon = METERS_PER_DEG * cos(Math.toRadians(meanLat))

        cumulativeMeters = DoubleArray(coords.size)
        for (i in 1 until coords.size) {
            cumulativeMeters[i] = cumulativeMeters[i - 1] + localDistance(coords[i - 1], coords[i])
        }
        totalLengthMeters = cumulativeMeters.last().coerceAtLeast(0.1)

        effectiveSteps = if (newRoute.steps.isNotEmpty()) {
            newRoute.steps
        } else {
            listOf(
                RouteStep(
                    index = 0,
                    distanceMeters = newRoute.totalDistanceMeters,
                    durationSeconds = newRoute.totalDurationSeconds,
                    roadName = newRoute.destinationName,
                    roadRef = "",
                    maneuverType = "arrive",
                    maneuverModifier = null,
                    maneuverLocation = coords.last(),
                    roundaboutExit = null,
                    lanes = emptyList(),
                    geometryStartIndex = coords.lastIndex,
                ),
            )
        }

        lastSegmentIndex = 0
        currentStepIndex = if (effectiveSteps.size > 1 && effectiveSteps.first().maneuverType == "depart") {
            1
        } else {
            0
        }
        approachedCurrentManeuver = false
        hasArrived = false
        passedWaypointCount = 0
        offRouteSinceMillis = null
        rerouteInFlight = false
        if (resetCooldown) {
            consecutiveRerouteFailures = 0
            cooldownUntilMillis = nowMillis
        }
    }

    fun onLocationUpdate(vehicle: VehicleState, nowMillis: Long): NavigationUpdate {
        val projection = projectOntoRoute(vehicle.lat, vehicle.lon)
        lastSegmentIndex = projection.segmentIndex

        val alongMeters = projection.alongMeters
        advanceStepIfNeeded(projection.segmentIndex, alongMeters)

        val step = effectiveSteps[currentStepIndex]
        val stepCoordIndex = step.geometryStartIndex.coerceIn(0, cumulativeMeters.lastIndex)
        val maneuverAlong = cumulativeMeters[stepCoordIndex]
        val prevManeuverAlong = effectiveSteps.getOrNull(currentStepIndex - 1)?.let { prev ->
            cumulativeMeters[prev.geometryStartIndex.coerceIn(0, cumulativeMeters.lastIndex)]
        } ?: 0.0
        val approachDistance = (maneuverAlong - prevManeuverAlong).coerceAtLeast(0.0)
        val distToNextManeuver = (maneuverAlong - alongMeters).coerceAtLeast(0.0)

        val nextStep = effectiveSteps.getOrNull(currentStepIndex + 1)
        val distBetweenSteps = nextStep?.let { following ->
            val nextIdx = following.geometryStartIndex.coerceIn(0, cumulativeMeters.lastIndex)
            (cumulativeMeters[nextIdx] - maneuverAlong).coerceAtLeast(0.0)
        }

        // Lanes belong strictly to the upcoming maneuver step (OSRM intersections[0]).
        val lanes = if (step.lanes.size >= 2) step.lanes else emptyList()

        val remainingMeters = (totalLengthMeters - alongMeters).coerceAtLeast(0.0)
        val remainingDuration = estimateRemainingDuration(
            remainingMeters = remainingMeters,
            distToNextManeuver = distToNextManeuver,
            approachDistance = approachDistance,
        )

        val vehiclePoint = GeoPoint(vehicle.lat, vehicle.lon)
        val directToDestMeters = localDistance(vehiclePoint, route.destinationLocation)
        val directToEndMeters = localDistance(vehiclePoint, route.coordinates.last())
        val closestEndMeters = min(directToDestMeters, directToEndMeters)
        val isOnLastStep = currentStepIndex >= effectiveSteps.lastIndex
        val passedEndOfRoute = isOnLastStep &&
            projection.segmentIndex >= route.coordinates.lastIndex - 1 &&
            alongMeters >= totalLengthMeters - 1.0 &&
            closestEndMeters <= arrivalRadiusMeters * ARRIVAL_OVERSHOOT_FACTOR
        if (!hasArrived && isOnLastStep && (
                remainingMeters <= arrivalRadiusMeters ||
                    closestEndMeters <= arrivalRadiusMeters ||
                    passedEndOfRoute
                )
        ) {
            hasArrived = true
            offRouteSinceMillis = null
            rerouteInFlight = false
        }

        var rerouteRequired = false
        var backOnRoute = false
        val nearDestination = isOnLastStep && closestEndMeters <= ARRIVAL_NO_REROUTE_RADIUS_METERS
        if (!hasArrived && !nearDestination) {
            val ignoreNoisy = vehicle.accuracy > MAX_ACCURACY_METERS
            if (!ignoreNoisy) {
                val threshold = max(offRouteThresholdMeters, vehicle.accuracy.toDouble() + ACCURACY_MARGIN_METERS)
                if (projection.offsetMeters <= threshold) {
                    offRouteSinceMillis = null
                    consecutiveRerouteFailures = 0
                    if (rerouteInFlight) {
                        rerouteInFlight = false
                        backOnRoute = true
                    }
                } else if (!rerouteInFlight && nowMillis >= cooldownUntilMillis) {
                    val since = offRouteSinceMillis
                    if (since == null) {
                        offRouteSinceMillis = nowMillis
                    } else if (nowMillis - since >= offRouteDurationMillis) {
                        rerouteRequired = true
                        rerouteInFlight = true
                        offRouteSinceMillis = null
                        cooldownUntilMillis = nowMillis + rerouteCooldownMillis
                    }
                }
            }
        }

        val remainingCoords = buildRemainingCoordinates(projection)
        val tailCoords = buildTailCoordinates(alongMeters, projection.closestPoint)

        return NavigationUpdate(
            closestPointOnRoute = projection.closestPoint,
            crossTrackDistanceMeters = projection.offsetMeters,
            alongMeters = alongMeters,
            remainingRouteCoordinates = remainingCoords,
            passedTailCoordinates = tailCoords,
            currentStepIndex = currentStepIndex,
            currentStep = step,
            nextStep = nextStep,
            distanceBetweenCurrentAndNextStepMeters = distBetweenSteps,
            lanes = lanes,
            approachDistanceMeters = approachDistance,
            distanceToNextManeuverMeters = distToNextManeuver,
            remainingDistanceMeters = remainingMeters,
            remainingDurationSeconds = remainingDuration,
            arrived = hasArrived,
            rerouteRequired = rerouteRequired,
            backOnRoute = backOnRoute,
        )
    }

    private fun advanceStepIfNeeded(segmentIndex: Int, alongMeters: Double) {
        while (currentStepIndex < effectiveSteps.lastIndex) {
            val step = effectiveSteps[currentStepIndex]
            val maneuverIdx = step.geometryStartIndex.coerceIn(0, cumulativeMeters.lastIndex)
            val maneuverAlong = cumulativeMeters[maneuverIdx]
            val distToManeuver = maneuverAlong - alongMeters

            if (distToManeuver <= STEP_APPROACH_METERS) {
                approachedCurrentManeuver = true
            }

            val passedByGeometry = segmentIndex >= maneuverIdx && alongMeters >= maneuverAlong + STEP_PASS_MARGIN_METERS
            val passedAfterApproach = approachedCurrentManeuver && alongMeters > maneuverAlong &&
                (alongMeters - maneuverAlong) > STEP_DEPART_MARGIN_METERS

            if (passedByGeometry || passedAfterApproach) {
                if (step.maneuverType.equals("waypoint", ignoreCase = true)) {
                    passedWaypointCount++
                }
                currentStepIndex++
                approachedCurrentManeuver = false
            } else {
                break
            }
        }
    }

    private fun estimateRemainingDuration(
        remainingMeters: Double,
        distToNextManeuver: Double,
        approachDistance: Double,
    ): Double {
        if (totalLengthMeters <= 0.0) return 0.0
        val totalStepDuration = effectiveSteps.sumOf { it.durationSeconds.coerceAtLeast(0.0) }
        if (totalStepDuration > 0.0) {
            val prevDuration = effectiveSteps.getOrNull(currentStepIndex - 1)
                ?.durationSeconds?.coerceAtLeast(0.0) ?: 0.0
            val activeFraction = if (approachDistance > 0.0) {
                (distToNextManeuver / approachDistance).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            var remaining = prevDuration * activeFraction
            for (i in currentStepIndex until effectiveSteps.size) {
                remaining += effectiveSteps[i].durationSeconds.coerceAtLeast(0.0)
            }
            return remaining
        }
        val ratio = (remainingMeters / totalLengthMeters).coerceIn(0.0, 1.0)
        return route.totalDurationSeconds * ratio
    }

    private data class SegmentProjection(
        val segmentIndex: Int,
        val closestPoint: GeoPoint,
        val alongMeters: Double,
        val offsetMeters: Double,
    )

    private fun projectOntoRoute(lat: Double, lon: Double): SegmentProjection {
        val lastSeg = route.coordinates.lastIndex - 1
        val fromSeg = max(0, lastSegmentIndex - FORWARD_WINDOW_BEHIND_SEGMENTS)
        val toSeg = findForwardWindowEnd(lastSegmentIndex, lastSeg)

        val local = projectRange(lat, lon, fromSeg, toSeg)
        if (local.offsetMeters <= LOCAL_MATCH_MAX_OFFSET_METERS) return local

        val global = projectRange(lat, lon, 0, lastSeg)
        return if (global.offsetMeters + 5.0 < local.offsetMeters) global else local
    }

    private fun findForwardWindowEnd(fromSeg: Int, lastSeg: Int): Int {
        val startDist = cumulativeMeters[fromSeg.coerceIn(0, cumulativeMeters.lastIndex)]
        var idx = fromSeg.coerceIn(0, lastSeg)
        while (idx < lastSeg && cumulativeMeters[idx + 1] - startDist < FORWARD_WINDOW_AHEAD_METERS) {
            idx++
        }
        return min(lastSeg, max(idx, fromSeg + MIN_FORWARD_SEGMENTS))
    }

    private fun projectRange(lat: Double, lon: Double, startSeg: Int, endSeg: Int): SegmentProjection {
        val coords = route.coordinates
        var bestDistSq = Double.MAX_VALUE
        var bestSeg = startSeg
        var bestPoint = coords[startSeg]
        var bestAlong = cumulativeMeters[startSeg]

        for (i in startSeg..endSeg) {
            val a = coords[i]
            val b = coords[i + 1]
            val abx = (b.lon - a.lon) * metersPerDegLon
            val aby = (b.lat - a.lat) * METERS_PER_DEG
            val apx = (lon - a.lon) * metersPerDegLon
            val apy = (lat - a.lat) * METERS_PER_DEG
            val lenSq = abx * abx + aby * aby
            val t = if (lenSq > 0.0) ((apx * abx + apy * aby) / lenSq).coerceIn(0.0, 1.0) else 0.0
            val dx = apx - abx * t
            val dy = apy - aby * t
            val distSq = dx * dx + dy * dy
            if (distSq < bestDistSq) {
                bestDistSq = distSq
                bestSeg = i
                bestPoint = GeoPoint(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
                bestAlong = cumulativeMeters[i] + t * (cumulativeMeters[i + 1] - cumulativeMeters[i])
            }
        }
        return SegmentProjection(
            segmentIndex = bestSeg,
            closestPoint = bestPoint,
            alongMeters = bestAlong,
            offsetMeters = sqrt(bestDistSq),
        )
    }

    private fun buildRemainingCoordinates(projection: SegmentProjection): List<GeoPoint> {
        val coords = route.coordinates
        val nextVertex = (projection.segmentIndex + 1).coerceAtMost(coords.lastIndex)
        val result = ArrayList<GeoPoint>(coords.size - nextVertex + 1)
        result += projection.closestPoint
        for (i in nextVertex until coords.size) {
            result += coords[i]
        }
        if (result.size < 2) {
            result += coords.last()
        }
        return result
    }

    private fun buildTailCoordinates(alongMeters: Double, closestPoint: GeoPoint): List<GeoPoint> {
        val tailStart = (alongMeters - tailLengthMeters).coerceAtLeast(0.0)
        if (alongMeters - tailStart < 1.0) return emptyList()
        val coords = route.coordinates
        val result = ArrayList<GeoPoint>()
        result += pointAt(tailStart)
        for (i in 1 until coords.size) {
            val d = cumulativeMeters[i]
            if (d > tailStart && d < alongMeters) {
                result += coords[i]
            } else if (d >= alongMeters) {
                break
            }
        }
        result += closestPoint
        return result
    }

    private fun pointAt(meters: Double): GeoPoint {
        val clamped = meters.coerceIn(0.0, totalLengthMeters)
        val coords = route.coordinates
        var idx = 0
        while (idx < coords.size - 2 && cumulativeMeters[idx + 1] < clamped) idx++
        val segLen = cumulativeMeters[idx + 1] - cumulativeMeters[idx]
        val t = if (segLen > 0.0) ((clamped - cumulativeMeters[idx]) / segLen).coerceIn(0.0, 1.0) else 0.0
        val a = coords[idx]
        val b = coords[idx + 1]
        return GeoPoint(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
    }

    private fun localDistance(a: GeoPoint, b: GeoPoint): Double {
        val dx = (b.lon - a.lon) * metersPerDegLon
        val dy = (b.lat - a.lat) * METERS_PER_DEG
        return sqrt(dx * dx + dy * dy)
    }

    companion object {
        const val DEFAULT_OFF_ROUTE_THRESHOLD_METERS = 40.0
        const val DEFAULT_OFF_ROUTE_DURATION_MILLIS = 3_000L
        const val DEFAULT_REROUTE_COOLDOWN_MILLIS = 8_000L
        const val MAX_REROUTE_COOLDOWN_MILLIS = 60_000L
        const val DEFAULT_ARRIVAL_RADIUS_METERS = 40.0
        const val DEFAULT_TAIL_LENGTH_METERS = 30.0

        private const val ARRIVAL_OVERSHOOT_FACTOR = 1.5
        private const val ARRIVAL_NO_REROUTE_RADIUS_METERS = 60.0

        private const val METERS_PER_DEG = 111_320.0
        private const val ACCURACY_MARGIN_METERS = 10.0
        private const val MAX_ACCURACY_METERS = 65f
        private const val FORWARD_WINDOW_BEHIND_SEGMENTS = 3
        private const val FORWARD_WINDOW_AHEAD_METERS = 350.0
        private const val MIN_FORWARD_SEGMENTS = 12
        private const val LOCAL_MATCH_MAX_OFFSET_METERS = 40.0
        private const val STEP_APPROACH_METERS = 18.0
        private const val STEP_PASS_MARGIN_METERS = 6.0
        private const val STEP_DEPART_MARGIN_METERS = 4.0
    }
}
