package com.vicemaps.vicenav.location

import kotlin.math.exp

/**
 * Smooths heading values coming from any [LocationTracker].
 *
 * - Below [minSpeedKmh] the last valid bearing is frozen, so the camera and the HUD do not
 *   spin while the vehicle is stopped at a traffic light.
 * - Above the threshold the bearing moves toward the raw value along the shortest angular
 *   path, which handles the 359 deg -> 0 deg wrap-around without a full turn.
 */
class BearingSmoother(
    /** Lower while walking or cycling, where 5 km/h is already full speed. */
    @Volatile var minSpeedKmh: Float = DEFAULT_MIN_SPEED_KMH,
    private val responseSeconds: Float = DEFAULT_RESPONSE_SECONDS,
) {
    private var lastBearing: Float? = null

    val current: Float?
        get() = lastBearing

    fun reset() {
        lastBearing = null
    }

    /**
     * @param rawBearingDeg heading reported by the sensor, in degrees clockwise from north.
     *        Pass `null` when the fix has no valid bearing.
     * @param speedKmh current speed in km/h.
     * @param dtSeconds time since the previous fix.
     * @return a stable heading in the range [0, 360).
     */
    fun smooth(rawBearingDeg: Float?, speedKmh: Float, dtSeconds: Float): Float {
        val previous = lastBearing
        val raw = rawBearingDeg
            ?.takeIf { it.isFinite() }
            ?.let(::normalize)

        if (speedKmh < minSpeedKmh) {
            val frozen = previous ?: raw ?: 0f
            lastBearing = frozen
            return frozen
        }

        if (raw == null) {
            val frozen = previous ?: 0f
            lastBearing = frozen
            return frozen
        }

        if (previous == null) {
            lastBearing = raw
            return raw
        }

        val dt = dtSeconds.coerceIn(MIN_DT_SECONDS, MAX_DT_SECONDS)
        val alpha = 1f - exp(-dt / responseSeconds.coerceAtLeast(0.01f))
        val next = normalize(previous + shortestDelta(previous, raw) * alpha)
        lastBearing = next
        return next
    }

    companion object {
        const val DEFAULT_MIN_SPEED_KMH = 5f
        const val DEFAULT_RESPONSE_SECONDS = 0.35f
        private const val MIN_DT_SECONDS = 0.05f
        private const val MAX_DT_SECONDS = 3f

        fun normalize(deg: Float): Float {
            val mod = deg % 360f
            return if (mod < 0f) mod + 360f else mod
        }

        /**
         * Signed angular difference in degrees, in the range [-180, 180).
         */
        fun shortestDelta(fromDeg: Float, toDeg: Float): Float =
            (toDeg - fromDeg + 540f) % 360f - 180f
    }
}
