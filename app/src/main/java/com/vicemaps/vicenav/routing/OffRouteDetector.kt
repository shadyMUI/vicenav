package com.vicemaps.vicenav.routing

import kotlin.math.max

/** Outcome of evaluating a single position fix against the active route corridor. */
enum class OffRouteDecision {
    /** Vehicle is within the route corridor (or returned to it). */
    ON_ROUTE,

    /** Deviation is not yet confirmed, GPS fix is too noisy, or a reroute/cooldown is active. */
    WAITING,

    /** Sustained deviation confirmed and cooldown elapsed: request a new route now. */
    TRIGGER_REROUTE,
}

/**
 * Pure state machine that decides when active guidance has left its planned route and should
 * trigger an automatic reroute.
 *
 * Three guards prevent false triggers in urban canyons and avoid spamming the routing server:
 * - fixes with poor GPS accuracy ([maxAccuracyMeters]) are ignored
 * - the threshold widens with GPS uncertainty: `max(baseThresholdMeters, accuracy + margin)`
 * - [requiredConsecutiveFixes] consecutive off-route fixes are required, followed by a cooldown
 *   after each reroute attempt ([successCooldownMillis] / [failureCooldownMillis])
 */
class OffRouteDetector(
    private val baseThresholdMeters: Double = DEFAULT_BASE_THRESHOLD_METERS,
    private val accuracyMarginMeters: Double = DEFAULT_ACCURACY_MARGIN_METERS,
    private val maxAccuracyMeters: Float = DEFAULT_MAX_ACCURACY_METERS,
    private val requiredConsecutiveFixes: Int = DEFAULT_REQUIRED_CONSECUTIVE_FIXES,
    private val successCooldownMillis: Long = DEFAULT_SUCCESS_COOLDOWN_MILLIS,
    private val failureCooldownMillis: Long = DEFAULT_FAILURE_COOLDOWN_MILLIS,
) {
    private var consecutiveOffRouteFixes = 0
    private var cooldownUntilMillis = 0L

    fun onFix(
        offsetMeters: Double,
        accuracyMeters: Float,
        nowMillis: Long,
        isRerouting: Boolean,
    ): OffRouteDecision {
        if (accuracyMeters > maxAccuracyMeters) return OffRouteDecision.WAITING

        val threshold = max(baseThresholdMeters, accuracyMeters.toDouble() + accuracyMarginMeters)
        if (offsetMeters <= threshold) {
            consecutiveOffRouteFixes = 0
            return OffRouteDecision.ON_ROUTE
        }

        if (isRerouting || nowMillis < cooldownUntilMillis) {
            return OffRouteDecision.WAITING
        }

        consecutiveOffRouteFixes++
        if (consecutiveOffRouteFixes >= requiredConsecutiveFixes) {
            consecutiveOffRouteFixes = 0
            return OffRouteDecision.TRIGGER_REROUTE
        }
        return OffRouteDecision.WAITING
    }

    fun onRerouteSucceeded(nowMillis: Long) {
        consecutiveOffRouteFixes = 0
        cooldownUntilMillis = nowMillis + successCooldownMillis
    }

    fun onRerouteFailed(nowMillis: Long) {
        consecutiveOffRouteFixes = 0
        cooldownUntilMillis = nowMillis + failureCooldownMillis
    }

    fun reset() {
        consecutiveOffRouteFixes = 0
        cooldownUntilMillis = 0L
    }

    companion object {
        const val DEFAULT_BASE_THRESHOLD_METERS = 35.0
        const val DEFAULT_ACCURACY_MARGIN_METERS = 10.0
        const val DEFAULT_MAX_ACCURACY_METERS = 65f
        const val DEFAULT_REQUIRED_CONSECUTIVE_FIXES = 3
        const val DEFAULT_SUCCESS_COOLDOWN_MILLIS = 8_000L
        const val DEFAULT_FAILURE_COOLDOWN_MILLIS = 10_000L
    }
}
