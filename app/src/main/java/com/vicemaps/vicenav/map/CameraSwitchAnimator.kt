package com.vicemaps.vicenav.map

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.core.model.VehicleState
import kotlin.math.max
import kotlin.math.min

/**
 * One camera pose used by the keyframe animator (independent of MapLibre and of Android).
 */
data class CameraPose(
    val lat: Double,
    val lon: Double,
    val zoom: Double,
    val pitchDeg: Double = 0.0,
    val bearingDeg: Double = 0.0,
)

enum class CameraLegKind {
    /** One of the 3 discrete ascending "scatti" of the search flight. */
    CLIMB,

    /** Horizontal high-altitude flight from the vehicle to the destination. */
    FLIGHT,

    /** One of the 3 discrete descending "scatti" landing on the destination. */
    DIVE,

    /** Standard short smooth transition (no flight). */
    EASE,

    /** One upward "scatto" of the compact return to the vehicle. */
    RETURN_UP,

    /** Fast flight back from the destination view to the vehicle. */
    RETURN_FLIGHT,

    /** One of the 2 downward "scatti" into the tilted 3D driving view. */
    RETURN_DOWN,
}

enum class CameraSwitchKind {
    /** Full 3-step climb -> horizontal flight -> 3-step dive landing on the destination. */
    SEARCH_FLIGHT,

    /** Short distance or manual "Panoramica" off: smooth 400 ms ease to the destination view. */
    EASE,

    /** Default Google Maps-style framing of the whole route bounds. */
    OVERVIEW,

    /** Compact ~650 ms return from the destination view to the vehicle 3D driving view. */
    RETURN,
}

data class CameraLeg(
    val kind: CameraLegKind,
    val from: CameraPose,
    val to: CameraPose,
    val durationMillis: Long,
)

/**
 * Ordered keyframes of a camera switch. [start] is always the vehicle position when a fix exists;
 * the current camera center is used only as a fallback.
 */
data class CameraSwitchPlan(
    val kind: CameraSwitchKind,
    val start: CameraPose,
    val legs: List<CameraLeg>,
    val totalDurationMillis: Long,
) {
    val end: CameraPose
        get() = legs.lastOrNull()?.to ?: start
}

/**
 * Pure camera switch logic: decides if the satellite-style flight is needed and builds the
 * keyframes for the search flight, the standard ease, the overview framing and the compact
 * return to driving view.
 */
object CameraSwitchAnimator {
    /** Below this geodesic distance the flight is skipped and a standard ease is used. */
    const val FAR_THRESHOLD_METERS = 1500.0
    const val TARGET_ZOOM = 16.5
    const val TARGET_PITCH_DEG = 0.0
    const val EASE_DURATION_MILLIS = 400L
    const val OVERVIEW_DURATION_MILLIS = 700L
    const val RETURN_DURATION_MILLIS = 650L

    private const val CLIMB_STEP_MILLIS = 170L
    private const val DIVE_STEP_MILLIS = 170L
    private const val RETURN_UP_MILLIS = 130L
    private const val RETURN_FLIGHT_MILLIS = 220L
    private const val RETURN_DOWN_MILLIS = 150L
    private val STEP_PROGRESS = doubleArrayOf(0.45, 0.8, 1.0)
    private val RETURN_DOWN_PROGRESS = doubleArrayOf(0.6, 1.0)

    /**
     * Dynamic peak altitude (zoom reached during the high horizontal flight):
     * - 1.5 km .. 10 km -> 11.8
     * - 10 km .. 60 km -> 9.5
     * - 60 km .. 250 km -> 7.4
     * - > 250 km -> 5.8
     */
    fun peakZoomFor(distanceMeters: Double): Double = when {
        distanceMeters < 10_000.0 -> 11.8
        distanceMeters < 60_000.0 -> 9.5
        distanceMeters <= 250_000.0 -> 7.4
        else -> 5.8
    }

    /** True when the toggle is ON and the destination is at least [FAR_THRESHOLD_METERS] away. */
    fun shouldUseFlight(enabled: Boolean, distanceMeters: Double): Boolean =
        enabled && distanceMeters >= FAR_THRESHOLD_METERS

    fun flightDurationMillis(distanceMeters: Double): Long = when {
        distanceMeters < 10_000.0 -> 900L
        distanceMeters < 60_000.0 -> 1100L
        distanceMeters <= 250_000.0 -> 1300L
        else -> 1600L
    }

    /** Animation origin: the vehicle fix in GPS and SIM, camera center only without a fix. */
    fun startPoint(vehicle: VehicleState?, fallbackCenter: GeoPoint): GeoPoint =
        vehicle?.let { GeoPoint(it.lat, it.lon) } ?: fallbackCenter

    fun landingPose(destination: GeoPoint): CameraPose =
        CameraPose(destination.lat, destination.lon, TARGET_ZOOM, TARGET_PITCH_DEG, 0.0)

    /**
     * Plan used when a route preview becomes ready after a destination search.
     * [currentCamera] supplies zoom/pitch/bearing while the starting coordinates always come
     * from [vehicle] (or [fallbackCenter] when no fix exists).
     */
    fun buildSearchPlan(
        vehicle: VehicleState?,
        fallbackCenter: GeoPoint,
        currentCamera: CameraPose,
        destination: GeoPoint,
        enabled: Boolean,
    ): CameraSwitchPlan {
        val origin = startPoint(vehicle, fallbackCenter)
        val startZoom = currentCamera.zoom.coerceIn(2.0, 22.0)
        val startPose = CameraPose(
            lat = origin.lat,
            lon = origin.lon,
            zoom = startZoom,
            pitchDeg = currentCamera.pitchDeg,
            bearingDeg = currentCamera.bearingDeg,
        )
        val distance = origin.distanceTo(destination)
        val landing = landingPose(destination)
        if (!enabled) {
            return CameraSwitchPlan(
                kind = CameraSwitchKind.OVERVIEW,
                start = startPose,
                legs = emptyList(),
                totalDurationMillis = OVERVIEW_DURATION_MILLIS,
            )
        }
        if (distance < FAR_THRESHOLD_METERS) {
            val leg = CameraLeg(CameraLegKind.EASE, startPose, landing, EASE_DURATION_MILLIS)
            return CameraSwitchPlan(
                kind = CameraSwitchKind.EASE,
                start = startPose,
                legs = listOf(leg),
                totalDurationMillis = EASE_DURATION_MILLIS,
            )
        }

        val peakZoom = peakZoomFor(distance)
        val legs = ArrayList<CameraLeg>(7)
        var from = startPose

        // Phase 1: 3 ascending steps centered on the vehicle.
        for (progress in STEP_PROGRESS) {
            val to = CameraPose(
                lat = origin.lat,
                lon = origin.lon,
                zoom = lerp(startZoom, peakZoom, progress),
                pitchDeg = lerp(startPose.pitchDeg, TARGET_PITCH_DEG, progress),
                bearingDeg = MapController.lerpAngle(startPose.bearingDeg, 0.0, progress),
            )
            legs.add(CameraLeg(CameraLegKind.CLIMB, from, to, CLIMB_STEP_MILLIS))
            from = to
        }

        // Phase 2: horizontal flight at peak altitude toward the destination.
        val cruise = CameraPose(destination.lat, destination.lon, peakZoom, TARGET_PITCH_DEG, 0.0)
        legs.add(CameraLeg(CameraLegKind.FLIGHT, from, cruise, flightDurationMillis(distance)))
        from = cruise

        // Phase 3: 3 descending steps landing on the destination (zoom 16.5, pitch 0°).
        for (progress in STEP_PROGRESS) {
            val to = CameraPose(
                lat = destination.lat,
                lon = destination.lon,
                zoom = lerp(peakZoom, TARGET_ZOOM, progress),
                pitchDeg = TARGET_PITCH_DEG,
                bearingDeg = 0.0,
            )
            legs.add(CameraLeg(CameraLegKind.DIVE, from, to, DIVE_STEP_MILLIS))
            from = to
        }

        return CameraSwitchPlan(
            kind = CameraSwitchKind.SEARCH_FLIGHT,
            start = startPose,
            legs = legs,
            totalDurationMillis = legs.sumOf { it.durationMillis },
        )
    }

    /** Smooth ~400 ms transition back to the destination view (used by "Panoramica" off). */
    fun buildEaseToDestinationPlan(currentCamera: CameraPose, destination: GeoPoint): CameraSwitchPlan {
        val start = currentCamera.copy(zoom = currentCamera.zoom.coerceIn(2.0, 22.0))
        val leg = CameraLeg(CameraLegKind.EASE, start, landingPose(destination), EASE_DURATION_MILLIS)
        return CameraSwitchPlan(
            kind = CameraSwitchKind.EASE,
            start = start,
            legs = listOf(leg),
            totalDurationMillis = EASE_DURATION_MILLIS,
        )
    }

    /** Google Maps-style overview framing (no legs: the renderer frames the route bounds). */
    fun buildOverviewPlan(currentCamera: CameraPose): CameraSwitchPlan =
        CameraSwitchPlan(
            kind = CameraSwitchKind.OVERVIEW,
            start = currentCamera,
            legs = emptyList(),
            totalDurationMillis = OVERVIEW_DURATION_MILLIS,
        )

    /**
     * Compact return played on "AVVIA": 1 upward step, fast flight to the vehicle, 2 downward
     * steps into the 3D driving view tilted behind the cursor. Total ~650 ms.
     */
    fun buildReturnPlan(
        currentCamera: CameraPose,
        vehicle: VehicleState,
        drivingCamera: MapCameraState,
        distanceMeters: Double,
    ): CameraSwitchPlan {
        val start = currentCamera.copy(zoom = currentCamera.zoom.coerceIn(2.0, 22.0))
        val cruiseZoom = min(start.zoom, peakZoomFor(max(distanceMeters, FAR_THRESHOLD_METERS)))
        val drivingPose = CameraPose(
            lat = vehicle.lat,
            lon = vehicle.lon,
            zoom = drivingCamera.zoom,
            pitchDeg = drivingCamera.pitchDeg,
            bearingDeg = drivingCamera.bearingDeg,
        )
        val legs = ArrayList<CameraLeg>(4)
        var from = start

        val up = CameraPose(start.lat, start.lon, cruiseZoom, TARGET_PITCH_DEG, 0.0)
        legs.add(CameraLeg(CameraLegKind.RETURN_UP, from, up, RETURN_UP_MILLIS))
        from = up

        val flight = CameraPose(vehicle.lat, vehicle.lon, cruiseZoom, TARGET_PITCH_DEG, 0.0)
        legs.add(CameraLeg(CameraLegKind.RETURN_FLIGHT, from, flight, RETURN_FLIGHT_MILLIS))
        from = flight

        for (progress in RETURN_DOWN_PROGRESS) {
            val to = CameraPose(
                lat = vehicle.lat,
                lon = vehicle.lon,
                zoom = lerp(cruiseZoom, drivingPose.zoom, progress),
                pitchDeg = lerp(TARGET_PITCH_DEG, drivingPose.pitchDeg, progress),
                bearingDeg = MapController.lerpAngle(0.0, drivingPose.bearingDeg, progress),
            )
            legs.add(CameraLeg(CameraLegKind.RETURN_DOWN, from, to, RETURN_DOWN_MILLIS))
            from = to
        }

        return CameraSwitchPlan(
            kind = CameraSwitchKind.RETURN,
            start = start,
            legs = legs,
            totalDurationMillis = legs.sumOf { it.durationMillis },
        )
    }

    /** Samples the interpolated pose at [elapsedMillis] from the start of [plan]. */
    fun poseAt(plan: CameraSwitchPlan, elapsedMillis: Float): CameraPose {
        if (plan.legs.isEmpty()) return plan.start
        val total = plan.totalDurationMillis.coerceAtLeast(1L).toDouble()
        val time = elapsedMillis.coerceIn(0f, total.toFloat()).toDouble()
        var accumulated = 0.0
        for (leg in plan.legs) {
            val duration = leg.durationMillis.coerceAtLeast(1L).toDouble()
            if (time <= accumulated + duration) {
                val local = ((time - accumulated) / duration).coerceIn(0.0, 1.0)
                return lerpPose(leg.from, leg.to, ease(leg.kind, local))
            }
            accumulated += duration
        }
        return plan.legs.last().to
    }

    private fun lerpPose(from: CameraPose, to: CameraPose, t: Double): CameraPose = CameraPose(
        lat = lerp(from.lat, to.lat, t),
        lon = lerp(from.lon, to.lon, t),
        zoom = lerp(from.zoom, to.zoom, t),
        pitchDeg = lerp(from.pitchDeg, to.pitchDeg, t),
        bearingDeg = MapController.lerpAngle(from.bearingDeg, to.bearingDeg, t),
    )

    private fun ease(kind: CameraLegKind, t: Double): Double = when (kind) {
        CameraLegKind.CLIMB,
        CameraLegKind.DIVE,
        CameraLegKind.RETURN_UP,
        CameraLegKind.RETURN_DOWN,
        -> 1.0 - (1.0 - t) * (1.0 - t) * (1.0 - t)
        CameraLegKind.FLIGHT,
        CameraLegKind.RETURN_FLIGHT,
        CameraLegKind.EASE,
        -> if (t < 0.5) 4.0 * t * t * t else 1.0 - Math.pow(-2.0 * t + 2.0, 3.0) / 2.0
    }

    private fun lerp(a: Double, b: Double, t: Double): Double = a + (b - a) * t
}
