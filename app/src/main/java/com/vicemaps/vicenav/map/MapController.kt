package com.vicemaps.vicenav.map

import com.vicemaps.vicenav.core.model.VehicleState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.exp

/**
 * Immutable camera description handed to a renderer (phone MapLibre view or Android Auto surface).
 */
data class MapCameraState(
    val lat: Double,
    val lon: Double,
    val zoom: Double,
    val bearingDeg: Double,
    val pitchDeg: Double,
)

/**
 * Interpolated vehicle pose drawn by the renderer (cursor position and heading).
 */
data class MarkerState(
    val lat: Double,
    val lon: Double,
    val bearingDeg: Double,
    /** Heading used to draw the location puck: device compass when stopped, travel bearing otherwise. */
    val puckBearingDeg: Double = bearingDeg,
)

/**
 * Tuning values for the "video game minimap" camera.
 *
 * Zoom and pitch are mapped linearly from speed: at 0 km/h the view is close and steep (59 deg),
 * above 100 km/h it is wider and flatter (43 deg). Tau values are the exponential smoothing time
 * constants used to glide between fixes. [vehicleScreenY] is where the vehicle sits on screen
 * (fraction of the height from the top); renderers turn it into a content padding so the road
 * ahead gets most of the view.
 */
data class MapCameraConfig(
    val defaultLat: Double = 25.7907,
    val defaultLon: Double = -80.1300,
    val defaultZoom: Double = 17.0,
    val defaultBearingDeg: Double = -18.0,
    val defaultPitchDeg: Double = 56.0,
    val minZoom: Double = 14.5,
    val maxZoom: Double = 18.4,
    val followZoomLowSpeed: Double = 17.8,
    val followZoomHighSpeed: Double = 15.8,
    val followPitchLowSpeed: Double = 58.0,
    val followPitchHighSpeed: Double = 46.0,
    val lowSpeedFloorKmh: Float = 30f,
    val speedRangeKmh: Float = 100f,
    val positionTauSeconds: Double = 0.32,
    val bearingTauSeconds: Double = 0.28,
    val zoomTauSeconds: Double = 0.90,
    val pitchTauSeconds: Double = 1.10,
    val recenterTauSeconds: Double = 0.35,
    val vehicleScreenY: Float = 0.68f,
    val deviceHeadingTauSeconds: Double = 0.12,
    val deviceHeadingMaxSpeedKmh: Float = 5f,
)

/**
 * UI-agnostic camera brain.
 *
 * Feed it fixes with [onLocation] and call [tick] once per display frame with the frame delta.
 * The controller interpolates the vehicle pose ([marker]) between fixes and derives the camera
 * from it, so the cursor stays locked on the focal point while following. While exploring the
 * view stays north-up; [setNavigationLock] switches it to the heading-up driving view used
 * during guidance. When the user pans the map, [onUserGesture] pauses following; [recenter]
 * resumes it with a short glide.
 */
class MapController(
    val config: MapCameraConfig = MapCameraConfig(),
) {
    private val initialCamera = MapCameraState(
        lat = config.defaultLat,
        lon = config.defaultLon,
        zoom = config.defaultZoom,
        bearingDeg = config.defaultBearingDeg,
        pitchDeg = config.defaultPitchDeg,
    )

    private val _camera = MutableStateFlow(initialCamera)
    val camera: StateFlow<MapCameraState> = _camera.asStateFlow()

    private val _isFollowing = MutableStateFlow(true)
    val isFollowing: StateFlow<Boolean> = _isFollowing.asStateFlow()

    private val _marker = MutableStateFlow<MarkerState?>(null)
    val marker: StateFlow<MarkerState?> = _marker.asStateFlow()

    private val _mapBearing = MutableStateFlow(normalizeBearing(initialCamera.bearingDeg))
    /** Live map rotation (degrees clockwise from north), updated on every camera move. */
    val mapBearing: StateFlow<Double> = _mapBearing.asStateFlow()

    private var target: MapCameraState? = null
    private var hasFix = false
    private var lastSpeedKmh = 0f
    private var deviceHeadingDeg: Float? = null
    private var smoothedDeviceHeadingDeg: Double? = null
    private var navigationLock = false
    private var compassAtLowSpeed = false

    // Camera minus marker, decaying to zero after a recenter so the camera glides back.
    private var offsetLat = 0.0
    private var offsetLon = 0.0
    private var offsetBearing = 0.0

    /** Speed-dependent 3D follow pose (zoom, pitch and heading-up bearing) for [state]. */
    fun followPoseFor(state: VehicleState): MapCameraState {
        val span = (config.speedRangeKmh - config.lowSpeedFloorKmh).coerceAtLeast(1f)
        val speedRatio = ((state.speedKmh - config.lowSpeedFloorKmh) / span).coerceIn(0f, 1f).toDouble()
        return MapCameraState(
            lat = state.lat,
            lon = state.lon,
            zoom = lerp(config.followZoomLowSpeed, config.followZoomHighSpeed, speedRatio)
                .coerceIn(config.minZoom, config.maxZoom),
            bearingDeg = normalizeBearing(state.bearing.toDouble()),
            pitchDeg = lerp(config.followPitchLowSpeed, config.followPitchHighSpeed, speedRatio),
        )
    }

    /**
     * Registers a new fix. The first fix after construction or [reset] snaps the camera exactly
     * onto the vehicle; later fixes become the target for [tick].
     */
    fun onLocation(state: VehicleState) {
        lastSpeedKmh = state.speedKmh
        val nextTarget = followPoseFor(state)
        target = nextTarget
        if (!hasFix) {
            hasFix = true
            _marker.value = MarkerState(
                lat = nextTarget.lat,
                lon = nextTarget.lon,
                bearingDeg = nextTarget.bearingDeg,
                puckBearingDeg = puckBearingFor(nextTarget.bearingDeg),
            )
            if (_isFollowing.value) {
                _camera.value = nextTarget.copy(bearingDeg = followBearingFor(nextTarget.bearingDeg))
            }
        }
    }

    /** Called by the map renderer on every camera move so the compass follows rotations live. */
    fun onMapBearingChanged(bearingDeg: Double) {
        val normalized = normalizeBearing(bearingDeg)
        if (_mapBearing.value != normalized) _mapBearing.value = normalized
    }

    /**
     * Device pointing direction in degrees clockwise from north (rotation vector sensor), or
     * `null` to rotate the puck with the travel bearing only (simulation or no sensor).
     */
    fun setDeviceHeading(deg: Float?) {
        val normalized = deg?.takeIf { it.isFinite() }?.let { normalizeBearing(it.toDouble()) }
        deviceHeadingDeg = normalized?.toFloat()
        if (normalized == null) {
            smoothedDeviceHeadingDeg = null
        } else if (smoothedDeviceHeadingDeg == null) {
            smoothedDeviceHeadingDeg = normalized
        }
    }

    /**
     * Locks the view like a car navigator while guidance is active: heading-up camera and the
     * puck always pointing along the travel direction (the phone compass is ignored at rest).
     * Without the lock (Explore) the camera follows the vehicle north-up.
     * User gestures still pause following; [recenter] resumes the current follow behaviour.
     *
     * [useCompassAtLowSpeed] keeps the puck on the device heading at low speed also while locked:
     * for walking, where the phone points where the user looks and GPS bearings are unreliable.
     */
    fun setNavigationLock(enabled: Boolean, useCompassAtLowSpeed: Boolean = false) {
        compassAtLowSpeed = enabled && useCompassAtLowSpeed
        if (navigationLock == enabled) return
        navigationLock = enabled
        if (!_isFollowing.value) return
        // Glide between north-up (Explore) and heading-up (navigation) instead of snapping.
        val currentBearing = _camera.value.bearingDeg
        val targetBearing = if (enabled) {
            _marker.value?.bearingDeg ?: currentBearing
        } else {
            NORTH_BEARING_DEG
        }
        offsetBearing = shortestAngleDelta(targetBearing, currentBearing)
    }

    /** Called when the driver drags/rotates/tilts the map by hand. */
    fun onUserGesture() {
        _isFollowing.value = false
    }

    /**
     * Re-enables camera following; the camera then glides back onto the vehicle, north-up in
     * Explore or heading-up during navigation.
     */
    fun recenter() {
        if (_isFollowing.value) return
        val pose = _marker.value
        val current = _camera.value
        if (pose != null) {
            offsetLat = current.lat - pose.lat
            offsetLon = current.lon - pose.lon
            offsetBearing = shortestAngleDelta(followBearingFor(pose.bearingDeg), current.bearingDeg)
        }
        _isFollowing.value = true
    }

    /**
     * Keeps the internal camera in sync with a map that the user moved while following was off,
     * so [recenter] starts its glide from the visible position instead of jumping.
     */
    fun syncCamera(lat: Double, lon: Double, zoom: Double, bearingDeg: Double, pitchDeg: Double) {
        if (_isFollowing.value) return
        _camera.value = MapCameraState(
            lat = lat,
            lon = lon,
            zoom = zoom.coerceIn(MIN_SYNC_ZOOM, MAX_SYNC_ZOOM),
            bearingDeg = normalizeBearing(bearingDeg),
            pitchDeg = pitchDeg,
        )
    }

    /** Returns to the default overview and re-enables following (used when the source changes). */
    fun reset() {
        target = null
        hasFix = false
        offsetLat = 0.0
        offsetLon = 0.0
        offsetBearing = 0.0
        _marker.value = null
        _isFollowing.value = true
        navigationLock = false
        compassAtLowSpeed = false
        lastSpeedKmh = 0f
        smoothedDeviceHeadingDeg = deviceHeadingDeg?.toDouble()
        _camera.value = initialCamera
        _mapBearing.value = normalizeBearing(initialCamera.bearingDeg)
    }

    /**
     * Advances the marker and camera interpolation by [deltaSeconds] and returns the camera.
     * The marker always moves; the camera only while following (otherwise it is unchanged).
     */
    fun tick(deltaSeconds: Double): MapCameraState {
        val current = _camera.value
        val goal = target
        val pose = _marker.value
        if (goal == null || pose == null || !hasFix) return current

        val dt = deltaSeconds.coerceIn(0.0, MAX_TICK_SECONDS)
        if (dt <= 0.0) return current

        val positionAlpha = alpha(dt, config.positionTauSeconds)
        val travelBearing = lerpAngle(pose.bearingDeg, goal.bearingDeg, alpha(dt, config.bearingTauSeconds))
        updateDeviceHeading(dt)
        val nextPose = MarkerState(
            lat = lerp(pose.lat, goal.lat, positionAlpha),
            lon = lerp(pose.lon, goal.lon, positionAlpha),
            bearingDeg = travelBearing,
            puckBearingDeg = puckBearingFor(travelBearing),
        )
        _marker.value = nextPose
        if (!_isFollowing.value) return current

        val decay = 1.0 - alpha(dt, config.recenterTauSeconds)
        offsetLat *= decay
        offsetLon *= decay
        offsetBearing *= decay

        val next = MapCameraState(
            lat = nextPose.lat + offsetLat,
            lon = nextPose.lon + offsetLon,
            zoom = lerp(current.zoom, goal.zoom, alpha(dt, config.zoomTauSeconds)),
            bearingDeg = normalizeBearing(followBearingFor(nextPose.bearingDeg) + offsetBearing),
            pitchDeg = lerp(current.pitchDeg, goal.pitchDeg, alpha(dt, config.pitchTauSeconds)),
        )
        _camera.value = next
        return next
    }

    private fun alpha(dt: Double, tau: Double): Double =
        1.0 - exp(-dt / tau.coerceAtLeast(MIN_TAU_SECONDS))

    private fun updateDeviceHeading(dt: Double) {
        val raw = deviceHeadingDeg?.toDouble()
        if (raw == null) {
            smoothedDeviceHeadingDeg = null
            return
        }
        val current = smoothedDeviceHeadingDeg
        smoothedDeviceHeadingDeg = if (current == null) {
            raw
        } else {
            lerpAngle(current, raw, alpha(dt, config.deviceHeadingTauSeconds))
        }
    }

    /** Heading-up behind the vehicle during guidance; north-up while exploring. */
    private fun followBearingFor(travelBearingDeg: Double): Double =
        if (navigationLock) travelBearingDeg else NORTH_BEARING_DEG

    private fun puckBearingFor(travelBearingDeg: Double): Double {
        if (navigationLock && !compassAtLowSpeed) return travelBearingDeg
        val heading = smoothedDeviceHeadingDeg
        return if (heading != null && lastSpeedKmh < config.deviceHeadingMaxSpeedKmh) {
            heading
        } else {
            travelBearingDeg
        }
    }

    companion object {
        private const val MAX_TICK_SECONDS = 0.2
        private const val MIN_TAU_SECONDS = 0.01
        private const val MIN_SYNC_ZOOM = 1.0
        private const val MAX_SYNC_ZOOM = 24.0
        private const val NORTH_BEARING_DEG = 0.0

        fun lerp(a: Double, b: Double, t: Double): Double = a + (b - a) * t

        fun normalizeBearing(deg: Double): Double {
            val mod = deg % 360.0
            return if (mod < 0.0) mod + 360.0 else mod
        }

        /** Signed shortest angular delta in degrees, in [-180, 180). */
        fun shortestAngleDelta(from: Double, to: Double): Double =
            ((to - from + 540.0) % 360.0) - 180.0

        fun lerpAngle(from: Double, to: Double, t: Double): Double =
            normalizeBearing(from + shortestAngleDelta(from, to) * t)
    }
}
