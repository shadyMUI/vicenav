package com.vicemaps.vicenav.location

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.core.model.VehicleState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Deterministic driving simulator used to test camera rotation, tilt, interpolation and the HUD
 * without GPS or a real drive. It emits 1 Hz fixes just like [GpsLocationTracker].
 *
 * By default it drives the South Beach (Miami) loop: Alton Road north, 15th Street east,
 * Ocean Drive south and 5th Street west, accelerating up to 70 km/h, slowing for the corners
 * and stopping at four traffic lights. [setRoute] switches to any other road geometry (e.g. a
 * route computed by OSRM): open routes slow down for curves automatically and stop at the end.
 * [setPaused] holds the vehicle in place (used while a route is being previewed).
 */
class MockDriveTracker(
    route: MockRoute = MockRoute.SouthBeachLoop,
    private val tickMillis: Long = 1000L,
) : LocationTracker {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val smoother = BearingSmoother()
    private val lock = Any()

    private val _fixes = MutableStateFlow<VehicleState?>(null)
    override val fixes: StateFlow<VehicleState?> = _fixes.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    override val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private var job: Job? = null
    private var route: MockRoute = route
    private var distanceMeters = 0.0
    private var speedMs = 0.0
    private var nextStopIndex = 0
    private var nextTurnIndex = 0
    private var holdSeconds = 0.0
    private var paused = false

    override fun start() {
        if (job?.isActive == true) return

        _isRunning.value = true
        if (_fixes.value == null) {
            synchronized(lock) { publishFix(dtSeconds = 1f) }
        }

        job = scope.launch {
            var lastNanos = System.nanoTime()
            while (isActive) {
                delay(tickMillis)
                val now = System.nanoTime()
                val dt = ((now - lastNanos) / 1_000_000_000.0).coerceIn(0.2, 2.0)
                lastNanos = now
                synchronized(lock) {
                    advance(dt)
                    publishFix(dt.toFloat())
                }
            }
        }
    }

    override fun stop() {
        job?.cancel()
        job = null
        _isRunning.value = false
    }

    /**
     * Drives [newRoute] from [startMeters] along it. The current speed is kept, so switching from
     * the loop to a freshly computed route does not jerk the vehicle.
     */
    fun setRoute(newRoute: MockRoute, startMeters: Double = 0.0) {
        synchronized(lock) {
            route = newRoute
            distanceMeters = startMeters.coerceIn(0.0, newRoute.totalLengthMeters)
            val fraction = distanceMeters / newRoute.totalLengthMeters
            nextStopIndex = newRoute.stops.indexOfFirst { it.fraction > fraction }
                .let { if (it < 0) newRoute.stops.size else it }
            nextTurnIndex = newRoute.turns.indexOfFirst { it.distanceMeters > distanceMeters - TURN_EXIT_METERS }
                .let { if (it < 0) newRoute.turns.size else it }
            holdSeconds = 0.0
            publishFix(dtSeconds = 1f)
        }
    }

    /** Holds the vehicle in place (speed 0) until resumed. */
    fun setPaused(value: Boolean) {
        synchronized(lock) {
            paused = value
            if (value) {
                speedMs = 0.0
                publishFix(dtSeconds = 1f)
            }
        }
    }

    private fun advance(dtSeconds: Double) {
        val steps = PHYSICS_SUBSTEPS
        val stepSeconds = dtSeconds / steps
        repeat(steps) { stepPhysics(stepSeconds) }
    }

    private fun stepPhysics(h: Double) {
        if (paused) {
            speedMs = 0.0
            return
        }
        val total = route.totalLengthMeters
        var targetMs = route.cruiseSpeedKmh(distanceMeters / total) / 3.6

        val stop = route.stops.getOrNull(nextStopIndex)
        if (stop != null) {
            val distToStop = stop.fraction * total - distanceMeters
            if (distToStop <= STOP_REACH_METERS) {
                if (holdSeconds >= stop.holdSeconds) {
                    nextStopIndex++
                    holdSeconds = 0.0
                } else {
                    targetMs = 0.0
                    if (speedMs <= STOPPED_SPEED_MS) holdSeconds += h
                }
            } else if (distToStop < BRAKING_LOOKAHEAD_METERS) {
                targetMs = min(targetMs, brakingSpeed(0.0, distToStop - STOP_REACH_METERS, BRAKE_DECEL))
            }
        }

        // Curves: never reach a bend faster than its comfortable speed.
        while (nextTurnIndex < route.turns.size &&
            route.turns[nextTurnIndex].distanceMeters < distanceMeters - TURN_EXIT_METERS
        ) {
            nextTurnIndex++
        }
        var turnIndex = nextTurnIndex
        while (turnIndex < route.turns.size) {
            val turn = route.turns[turnIndex]
            val ahead = turn.distanceMeters - distanceMeters
            if (ahead > TURN_LOOKAHEAD_METERS) break
            targetMs = min(targetMs, brakingSpeed(turn.speedKmh / 3.6, ahead, TURN_DECEL))
            turnIndex++
        }

        if (!route.loop) {
            targetMs = min(targetMs, brakingSpeed(0.0, total - distanceMeters - STOP_REACH_METERS, BRAKE_DECEL))
        }

        val diff = targetMs - speedMs
        val maxDelta = if (diff > 0.0) ACCELERATION * h else BRAKE_DECEL * h
        speedMs += diff.coerceIn(-maxDelta, maxDelta)
        if (speedMs < CREEP_SPEED_MS) speedMs = 0.0
        distanceMeters += speedMs * h

        if (distanceMeters >= total) {
            if (route.loop) {
                distanceMeters -= total
                nextStopIndex = 0
                nextTurnIndex = 0
                holdSeconds = 0.0
            } else {
                // Arrived: park on the destination.
                distanceMeters = total
                speedMs = 0.0
            }
        }
    }

    private fun publishFix(dtSeconds: Float) {
        val sample = route.sampleAt(distanceMeters)
        val speedKmh = (speedMs * 3.6).toFloat()
        val bearing = smoother.smooth(sample.bearingDeg, speedKmh, dtSeconds)
        _fixes.value = VehicleState(
            lat = sample.lat,
            lon = sample.lon,
            speedKmh = speedKmh,
            bearing = bearing,
            accuracy = MOCK_ACCURACY_METERS,
            timestamp = System.currentTimeMillis(),
        )
    }

    private companion object {
        const val PHYSICS_SUBSTEPS = 10
        const val ACCELERATION = 2.4 // m/s^2
        const val BRAKE_DECEL = 3.2 // m/s^2
        const val TURN_DECEL = 2.2 // m/s^2, gentler braking before curves
        const val STOP_REACH_METERS = 1.5
        const val BRAKING_LOOKAHEAD_METERS = 90.0
        const val TURN_LOOKAHEAD_METERS = 220.0
        const val TURN_EXIT_METERS = 6.0
        const val STOPPED_SPEED_MS = 0.2
        const val CREEP_SPEED_MS = 0.05
        const val MOCK_ACCURACY_METERS = 4.5f

        /** Highest speed from which the vehicle can still slow to [targetMs] within [distance]. */
        fun brakingSpeed(targetMs: Double, distance: Double, decel: Double): Double =
            if (distance <= 0.0) targetMs else sqrt(targetMs * targetMs + 2.0 * decel * distance)
    }
}

data class MockStop(val fraction: Double, val holdSeconds: Double)

data class MockZone(val startFraction: Float, val endFraction: Float, val speedKmh: Float)

/** A bend at [distanceMeters] along the route that should be taken at most at [speedKmh]. */
data class MockTurn(val distanceMeters: Double, val speedKmh: Float)

data class RouteSample(val lat: Double, val lon: Double, val bearingDeg: Float)

/**
 * A polyline with speed zones and traffic-light stops expressed as fractions of the total
 * length, so timing stays correct regardless of small edits to the coordinates. [loop] routes
 * restart from the beginning; open routes end at the last point. [turns] add bend slowdowns.
 */
class MockRoute(
    val points: List<GeoPoint>,
    val zones: List<MockZone>,
    val stops: List<MockStop>,
    val loop: Boolean = true,
    val turns: List<MockTurn> = emptyList(),
) {
    private data class Segment(
        val start: GeoPoint,
        val end: GeoPoint,
        val startDistance: Double,
        val length: Double,
        val bearingDeg: Float,
    )

    private val segments: List<Segment>
    val totalLengthMeters: Double

    init {
        require(points.size >= 2) { "A mock route needs at least two points" }
        require(zones.isNotEmpty()) { "A mock route needs at least one speed zone" }

        val built = ArrayList<Segment>(points.size - 1)
        var cumulative = 0.0
        for (index in 0 until points.size - 1) {
            val start = points[index]
            val end = points[index + 1]
            val length = start.distanceTo(end)
            built += Segment(
                start = start,
                end = end,
                startDistance = cumulative,
                length = length,
                bearingDeg = bearingDegrees(start, end),
            )
            cumulative += length
        }
        segments = built
        totalLengthMeters = cumulative.coerceAtLeast(MIN_LENGTH_METERS)
    }

    fun cruiseSpeedKmh(fraction: Double): Float {
        val wrapped = if (loop) wrapFraction(fraction) else fraction.coerceIn(0.0, 1.0)
        return zones.firstOrNull { wrapped >= it.startFraction && wrapped < it.endFraction }?.speedKmh
            ?: zones.last().speedKmh
    }

    fun sampleAt(distanceMeters: Double): RouteSample {
        val wrapped = if (loop) {
            ((distanceMeters % totalLengthMeters) + totalLengthMeters) % totalLengthMeters
        } else {
            distanceMeters.coerceIn(0.0, totalLengthMeters)
        }
        // Zero-length segments (duplicate vertices) would give a meaningless bearing: skip them.
        val segment = segmentAt(wrapped)
        val t = if (segment.length > 0.0) {
            ((wrapped - segment.startDistance) / segment.length).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        return RouteSample(
            lat = segment.start.lat + (segment.end.lat - segment.start.lat) * t,
            lon = segment.start.lon + (segment.end.lon - segment.start.lon) * t,
            bearingDeg = segment.bearingDeg,
        )
    }

    /** First segment with a length that reaches [distance] (binary search: routes have thousands). */
    private fun segmentAt(distance: Double): Segment {
        var low = 0
        var high = segments.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (segments[middle].startDistance + segments[middle].length < distance) low = middle + 1 else high = middle
        }
        while (low < segments.size && segments[low].length <= 0.0) low++
        return segments.getOrNull(low) ?: segments.lastOrNull { it.length > 0.0 } ?: segments.last()
    }

    private fun wrapFraction(fraction: Double): Double {
        val mod = fraction % 1.0
        return if (mod < 0.0) mod + 1.0 else mod
    }

    /** Bends of an open route, from the heading change measured ±[TURN_WINDOW_METERS] around each vertex. */
    private fun detectTurns(): List<MockTurn> {
        val turns = ArrayList<MockTurn>()
        var along = 0.0
        for (index in 1 until points.size - 1) {
            along += points[index - 1].distanceTo(points[index])
            if (along < TURN_WINDOW_METERS || along > totalLengthMeters - TURN_WINDOW_METERS) continue
            val before = sampleAt(along - TURN_WINDOW_METERS)
            val after = sampleAt(along + TURN_WINDOW_METERS)
            val vertex = points[index]
            val inBearing = bearingDegrees(GeoPoint(before.lat, before.lon), vertex)
            val outBearing = bearingDegrees(vertex, GeoPoint(after.lat, after.lon))
            val delta = abs(((outBearing - inBearing + 540f) % 360f) - 180f).toDouble()
            val speed = turnSpeedKmh(delta) ?: continue
            val last = turns.lastOrNull()
            if (last != null && along - last.distanceMeters < TURN_MERGE_METERS) {
                if (speed < last.speedKmh) turns[turns.size - 1] = MockTurn(max(last.distanceMeters, along), speed)
            } else {
                turns += MockTurn(along, speed)
            }
        }
        return turns
    }

    companion object {
        private const val MIN_LENGTH_METERS = 0.5
        private const val TURN_WINDOW_METERS = 20.0
        private const val TURN_MERGE_METERS = 12.0

        private fun bearingDegrees(start: GeoPoint, end: GeoPoint): Float {
            val lat1 = Math.toRadians(start.lat)
            val lat2 = Math.toRadians(end.lat)
            val dLon = Math.toRadians(end.lon - start.lon)
            val y = sin(dLon) * cos(lat2)
            val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
            val degrees = Math.toDegrees(atan2(y, x))
            return ((degrees % 360.0 + 360.0) % 360.0).toFloat()
        }

        /** Comfortable cornering speed for a heading change of [angleDeg] over ~40 m. */
        internal fun turnSpeedKmh(angleDeg: Double): Float? = when {
            angleDeg >= 100.0 -> 18f
            angleDeg >= 70.0 -> 22f
            angleDeg >= 45.0 -> 28f
            angleDeg >= 25.0 -> 38f
            angleDeg >= 12.0 -> 52f
            else -> null
        }

        /**
         * Builds an open (non-looping) route from real road geometry, e.g. an OSRM result.
         * The cruise speed comes from the service estimate (average speed with some headroom,
         * clamped to 30-110 km/h); each bend gets a slowdown sized by its heading change.
         */
        fun fromPath(points: List<GeoPoint>, distanceMeters: Double, durationSeconds: Double): MockRoute {
            val averageKmh = if (durationSeconds > 0.0) distanceMeters / durationSeconds * 3.6 else 45.0
            val cruiseKmh = (averageKmh * 1.35).coerceIn(50.0, 65.0).toFloat()
            val zones = listOf(MockZone(0f, 1.0001f, cruiseKmh))
            val draft = MockRoute(points = points, zones = zones, stops = emptyList(), loop = false)
            return MockRoute(
                points = points,
                zones = zones,
                stops = emptyList(),
                loop = false,
                turns = draft.detectTurns(),
            )
        }

        /**
         * Alton Road -> 15th Street -> Ocean Drive -> 5th Street, about 4.9 km, following the
         * real street geometry of South Beach (Miami).
         * Corner fractions (from the polyline length):
         * 0.2883 Alton Road & 15th Street, 0.5240 15th Street & Ocean Drive,
         * 0.8198 Ocean Drive & 5th Street. Slow zones are centred on those corners.
         */
        val SouthBeachLoop = MockRoute(
            points = listOf(
                GeoPoint(25.77460, -80.14078), // Alton Road & 5th Street (start)
                GeoPoint(25.77800, -80.14085), // Alton Road northbound
                GeoPoint(25.78100, -80.14092),
                GeoPoint(25.78410, -80.14102),
                GeoPoint(25.78733, -80.14112), // Alton Road & 15th Street (corner)
                GeoPoint(25.78737, -80.13758), // 15th Street eastbound
                GeoPoint(25.78746, -80.13533),
                GeoPoint(25.78752, -80.13412),
                GeoPoint(25.78758, -80.13193),
                GeoPoint(25.78762, -80.13032),
                GeoPoint(25.78760, -80.12956), // 15th Street & Ocean Drive (corner)
                GeoPoint(25.78671, -80.12954), // Ocean Drive southbound
                GeoPoint(25.78523, -80.12975),
                GeoPoint(25.78392, -80.12995),
                GeoPoint(25.78268, -80.13014),
                GeoPoint(25.78166, -80.13037),
                GeoPoint(25.78038, -80.13065),
                GeoPoint(25.77917, -80.13091),
                GeoPoint(25.77801, -80.13116),
                GeoPoint(25.77679, -80.13143),
                GeoPoint(25.77559, -80.13169),
                GeoPoint(25.77475, -80.13198), // Ocean Drive & 5th Street (corner)
                GeoPoint(25.77469, -80.13242), // 5th Street westbound
                GeoPoint(25.77454, -80.13506),
                GeoPoint(25.77453, -80.13717),
                GeoPoint(25.77449, -80.13830),
                GeoPoint(25.77444, -80.14026),
                GeoPoint(25.77460, -80.14078), // back to Alton Road
            ),
            zones = listOf(
                MockZone(0.0000f, 0.2733f, 70f),
                MockZone(0.2733f, 0.3033f, 26f),
                MockZone(0.3033f, 0.5090f, 52f),
                MockZone(0.5090f, 0.5390f, 26f),
                MockZone(0.5390f, 0.8048f, 48f),
                MockZone(0.8048f, 0.8348f, 28f),
                MockZone(0.8348f, 0.9850f, 70f),
                MockZone(0.9850f, 1.0001f, 26f),
            ),
            stops = listOf(
                MockStop(0.1449, 4.0), // Alton Road (traffic light)
                MockStop(0.4757, 4.0), // 15th Street (traffic light)
                MockStop(0.6893, 5.0), // Ocean Drive (traffic light)
                MockStop(0.9258, 4.0), // 5th Street (traffic light)
            ),
        )
    }
}
