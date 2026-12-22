package com.vicemaps.vicenav.navigation

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.routing.SpeedCamera

/**
 * Decides when to sound the over-the-limit alert: only after driving more than [toleranceKmh]
 * above the limit for [sustainMillis] (no beep for a brief overshoot), then again every
 * [repeatMillis] while still speeding; a new speeding episode needs [cooldownMillis] of quiet.
 */
class OverspeedMonitor(
    private val toleranceKmh: Int = SPEEDING_TOLERANCE_KMH,
    private val sustainMillis: Long = 2_500L,
    private val repeatMillis: Long = 45_000L,
    private val cooldownMillis: Long = 15_000L,
) {
    private var speedingSince: Long? = null
    private var lastAlertAt: Long? = null

    /** True when the readout should turn red (above limit + tolerance). */
    fun isSpeeding(speedKmh: Float, limitKmh: Int?): Boolean =
        limitKmh != null && limitKmh > 0 && speedKmh > limitKmh + toleranceKmh

    /** Feeds one GPS sample; returns true when the alert sound should play now. */
    fun onSample(speedKmh: Float, limitKmh: Int?, nowMillis: Long): Boolean {
        if (!isSpeeding(speedKmh, limitKmh)) {
            speedingSince = null
            return false
        }
        val since = speedingSince ?: nowMillis.also { speedingSince = it }
        if (nowMillis - since < sustainMillis) return false
        val last = lastAlertAt
        val due = when {
            last == null -> true
            last < since -> nowMillis - last >= cooldownMillis // new episode
            else -> nowMillis - last >= repeatMillis // same episode, still speeding
        }
        if (due) lastAlertAt = nowMillis
        return due
    }

    fun reset() {
        speedingSince = null
        lastAlertAt = null
    }

    companion object {
        /** Same margin the speedometer uses before turning red. */
        const val SPEEDING_TOLERANCE_KMH = 5
    }
}

/**
 * Upcoming speed camera on the route.
 *
 * @property announce true exactly once per camera, when it first comes within warning range
 */
data class SpeedCameraAlert(
    val distanceMeters: Double,
    val limitKmh: Int?,
    val announce: Boolean,
)

/**
 * Tracks the speed cameras along the active route ([SpeedCamera.alongMeters] sorted) and warns
 * about the next one ahead: from 15 s of driving away, at least [minWarnMeters], at most
 * [maxWarnMeters]. Each camera is announced once.
 */
class SpeedCameraAlerter(
    cameras: List<SpeedCamera>,
    private val minWarnMeters: Double = 300.0,
    private val maxWarnMeters: Double = 800.0,
) {
    private var sorted = cameras.sortedBy { it.alongMeters }
    private val announced = HashSet<GeoPoint>()

    val count: Int get() = sorted.size

    /** Replaces the list as more of the route is loaded; cameras already announced stay so. */
    fun setCameras(cameras: List<SpeedCamera>) {
        sorted = cameras.sortedBy { it.alongMeters }
    }

    fun onProgress(alongMeters: Double, speedKmh: Float): SpeedCameraAlert? {
        val warnMeters = (speedKmh / 3.6 * 15.0).coerceIn(minWarnMeters, maxWarnMeters)
        // A camera just passed (within 20 m behind) is no longer shown.
        val index = sorted.indexOfFirst { it.alongMeters >= alongMeters - PASSED_MARGIN_METERS }
        if (index < 0) return null
        val camera = sorted[index]
        val distance = (camera.alongMeters - alongMeters).coerceAtLeast(0.0)
        if (distance > warnMeters) return null
        val announce = announced.add(camera.location)
        return SpeedCameraAlert(distance, camera.maxSpeedKmh, announce)
    }

    private companion object {
        const val PASSED_MARGIN_METERS = 20.0
    }
}
