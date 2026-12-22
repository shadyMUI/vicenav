package com.vicemaps.vicenav.navigation

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.core.model.VehicleState
import com.vicemaps.vicenav.routing.model.LaneInfo
import com.vicemaps.vicenav.routing.model.RouteResult
import com.vicemaps.vicenav.routing.model.RouteStep
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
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
    /** Road being driven now ([currentStep] names the road after the maneuver), empty if unknown. */
    val currentRoad: String = "",
)

/**
 * Pure, UI-agnostic Turn-by-Turn navigation engine.
 *
 * Projects vehicle positions onto the active [RouteResult] polyline (searching forward first so
 * overlapping or looping routes never jump backwards), tracks step advancement, computes exact
 * along-route distances and ETA, detects sustained off-route deviations (> 40 m for >= 3 s with
 * an 8 s cooldown), tracks passed intermediate stops ([passedWaypointCount]), and detects
 * destination arrival (<= 40 m on the final step).
 *
 * Where the route comes back on the same road (dead-end stop, U-turn) both legs are equally close:
 * the direction of travel and the progress made so far pick the leg being driven. A jump to a
 * distant part of the route needs two consistent fixes, and inaccurate fixes never move progress.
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

    /** Last accepted projection; starts at the beginning of the route. */
    private lateinit var lastProjection: SegmentProjection

    /** Furthest progress of the current approach, used to choose between overlapping legs. */
    private var referenceAlongMeters: Double = 0.0

    /** The first reliable fix may start anywhere on the route (e.g. a faster route found 20 s ago). */
    private var awaitingFirstFix: Boolean = true
    private var pendingJumpAlongMeters: Double? = null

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

        lastProjection = SegmentProjection(
            segmentIndex = 0,
            closestPoint = coords.first(),
            alongMeters = 0.0,
            offsetMeters = 0.0,
        )
        referenceAlongMeters = 0.0
        awaitingFirstFix = true
        pendingJumpAlongMeters = null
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
        // Tunnel and network fixes keep the last good progress: no step advance, no arrival.
        val reliable = vehicle.accuracy <= MAX_ACCURACY_METERS
        val projection = if (reliable) projectOntoRoute(vehicle) else lastProjection
        val alongMeters = projection.alongMeters
        if (reliable) {
            lastProjection = projection
            // Small steps back are GPS noise; a clear one is the vehicle really going back.
            if (alongMeters > referenceAlongMeters || alongMeters < referenceAlongMeters - BACKWARD_RESET_METERS) {
                referenceAlongMeters = alongMeters
            }
            advanceStepIfNeeded(projection.segmentIndex, alongMeters)
        }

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
        if (reliable && !hasArrived && isOnLastStep && (
                (remainingMeters <= arrivalRadiusMeters && projection.offsetMeters <= offRouteThresholdMeters) ||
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
            if (reliable) {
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
            currentRoad = currentRoadName(),
        )
    }

    /** Road entered at the previous maneuver; a stop's name is a place, not a road. */
    private fun currentRoadName(): String {
        val previous = effectiveSteps.getOrNull(currentStepIndex - 1) ?: return ""
        return if (previous.maneuverType.lowercase(Locale.ROOT) in NON_ROAD_TYPES) "" else previous.displayRoad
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

    private fun projectOntoRoute(vehicle: VehicleState): SegmentProjection {
        val heading = vehicle.bearing.toDouble().takeIf { vehicle.speedKmh > MIN_HEADING_SPEED_KMH }
        val firstFix = awaitingFirstFix
        awaitingFirstFix = false

        val lastSeg = route.coordinates.lastIndex - 1
        val fromSeg = max(0, lastProjection.segmentIndex - FORWARD_WINDOW_BEHIND_SEGMENTS)
        val toSeg = findForwardWindowEnd(lastProjection.segmentIndex, lastSeg)

        val local = projectRange(vehicle.lat, vehicle.lon, fromSeg, toSeg, heading)
        if (local.offsetMeters <= LOCAL_MATCH_MAX_OFFSET_METERS) {
            pendingJumpAlongMeters = null
            return local
        }

        val global = projectRange(vehicle.lat, vehicle.lon, 0, lastSeg, heading)
        val plausible = global.offsetMeters + 5.0 < local.offsetMeters &&
            global.offsetMeters <= offRouteThresholdMeters &&
            (heading == null || !isOppositeDirection(global.segmentIndex, heading, MAX_JUMP_HEADING_DIFF_DEG))
        val previousJump = pendingJumpAlongMeters
        pendingJumpAlongMeters = if (plausible) global.alongMeters else null
        val confirmed = firstFix ||
            (previousJump != null && abs(global.alongMeters - previousJump) <= JUMP_CONSISTENCY_METERS)
        if (!plausible || !confirmed) return local // the off-route timer asks for a reroute if needed
        pendingJumpAlongMeters = null
        referenceAlongMeters = global.alongMeters
        return global
    }

    /** Last segment within [FORWARD_WINDOW_AHEAD_METERS] of the last position, at least the next one. */
    private fun findForwardWindowEnd(fromSeg: Int, lastSeg: Int): Int {
        val startDist = lastProjection.alongMeters
        var idx = fromSeg.coerceIn(0, lastSeg)
        while (idx < lastSeg && cumulativeMeters[idx + 1] - startDist < FORWARD_WINDOW_AHEAD_METERS) {
            idx++
        }
        return min(lastSeg, max(idx, fromSeg + 1))
    }

    /**
     * Closest point of the route between two segments. When several passages of the route are
     * equally close (within [TIE_METERS]), those driven the other way are dropped if [headingDeg]
     * is known, then the one nearest to the progress so far wins; going back costs more.
     */
    private fun projectRange(
        lat: Double,
        lon: Double,
        startSeg: Int,
        endSeg: Int,
        headingDeg: Double?,
    ): SegmentProjection {
        val coords = route.coordinates
        val count = endSeg - startSeg + 1
        val offsets = DoubleArray(count)
        val fractions = DoubleArray(count)
        var bestOffset = Double.MAX_VALUE

        for (n in 0 until count) {
            val a = coords[startSeg + n]
            val b = coords[startSeg + n + 1]
            val abx = (b.lon - a.lon) * metersPerDegLon
            val aby = (b.lat - a.lat) * METERS_PER_DEG
            val apx = (lon - a.lon) * metersPerDegLon
            val apy = (lat - a.lat) * METERS_PER_DEG
            val lenSq = abx * abx + aby * aby
            val t = if (lenSq > 0.0) ((apx * abx + apy * aby) / lenSq).coerceIn(0.0, 1.0) else 0.0
            val dx = apx - abx * t
            val dy = apy - aby * t
            fractions[n] = t
            offsets[n] = sqrt(dx * dx + dy * dy)
            if (offsets[n] < bestOffset) bestOffset = offsets[n]
        }

        var chosen = -1
        var chosenOpposite = true
        var chosenCost = Double.MAX_VALUE
        for (n in 0 until count) {
            if (offsets[n] > bestOffset + TIE_METERS) continue
            // One candidate per passage: the segment closer than both its neighbours.
            if (n > 0 && offsets[n - 1] < offsets[n]) continue
            if (n < count - 1 && offsets[n + 1] < offsets[n]) continue
            val opposite = headingDeg != null &&
                isOppositeDirection(startSeg + n, headingDeg, MAX_TIE_HEADING_DIFF_DEG)
            if (opposite && !chosenOpposite) continue
            val advance = alongAt(startSeg + n, fractions[n]) - referenceAlongMeters
            val cost = if (advance >= -JITTER_METERS) abs(advance) else abs(advance) + BACKWARD_PENALTY_METERS
            if ((chosenOpposite && !opposite) || cost < chosenCost) {
                chosen = n
                chosenOpposite = opposite
                chosenCost = cost
            }
        }

        val seg = startSeg + chosen.coerceAtLeast(0)
        val t = fractions[seg - startSeg]
        val a = coords[seg]
        val b = coords[seg + 1]
        return SegmentProjection(
            segmentIndex = seg,
            closestPoint = GeoPoint(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t),
            alongMeters = alongAt(seg, t),
            offsetMeters = offsets[seg - startSeg],
        )
    }

    private fun alongAt(segmentIndex: Int, fraction: Double): Double =
        cumulativeMeters[segmentIndex] +
            fraction * (cumulativeMeters[segmentIndex + 1] - cumulativeMeters[segmentIndex])

    private fun isOppositeDirection(segmentIndex: Int, headingDeg: Double, maxDiffDeg: Double): Boolean {
        val a = route.coordinates[segmentIndex]
        val b = route.coordinates[segmentIndex + 1]
        val dx = (b.lon - a.lon) * metersPerDegLon
        val dy = (b.lat - a.lat) * METERS_PER_DEG
        if (dx == 0.0 && dy == 0.0) return false
        val diff = abs(Math.toDegrees(atan2(dx, dy)) - headingDeg) % 360.0
        return min(diff, 360.0 - diff) > maxDiffDeg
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

        /** Passages of the route closer than this to the best one count as equally close. */
        private const val TIE_METERS = 3.0
        private const val JITTER_METERS = 15.0
        private const val BACKWARD_PENALTY_METERS = 60.0
        private const val BACKWARD_RESET_METERS = 60.0

        /** Below this speed the GPS bearing is not trusted. */
        private const val MIN_HEADING_SPEED_KMH = 10f
        private const val MAX_TIE_HEADING_DIFF_DEG = 120.0
        private const val MAX_JUMP_HEADING_DIFF_DEG = 90.0

        /** Two fixes in a row must agree on where the vehicle rejoined the route. */
        private const val JUMP_CONSISTENCY_METERS = 200.0
        private val NON_ROAD_TYPES = setOf("waypoint", "arrive")
        private const val LOCAL_MATCH_MAX_OFFSET_METERS = 40.0
        private const val STEP_APPROACH_METERS = 18.0
        private const val STEP_PASS_MARGIN_METERS = 6.0
        private const val STEP_DEPART_MARGIN_METERS = 4.0
    }
}
