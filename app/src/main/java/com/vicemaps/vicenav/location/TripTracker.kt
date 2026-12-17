package com.vicemaps.vicenav.location

import com.vicemaps.vicenav.core.model.TripStats
import com.vicemaps.vicenav.core.model.VehicleState
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Accumulates [TripStats] from consecutive fixes.
 *
 * Small displacements while stopped are ignored to avoid GPS drift inflating the distance,
 * and teleport-sized jumps (for example after switching source) are rejected.
 */
class TripTracker {
    private var startedAtMillis: Long? = null
    private var lastFix: VehicleState? = null
    private var distanceMeters: Double = 0.0
    private var maxSpeedKmh: Float = 0f

    var stats: TripStats = TripStats()
        private set

    fun reset() {
        startedAtMillis = null
        lastFix = null
        distanceMeters = 0.0
        maxSpeedKmh = 0f
        stats = TripStats()
    }

    fun onFix(fix: VehicleState): TripStats {
        val start = startedAtMillis ?: fix.timestamp.also { startedAtMillis = it }
        val previous = lastFix
        if (previous != null) {
            val step = distanceMeters(previous.lat, previous.lon, fix.lat, fix.lon)
            if (fix.speedKmh >= MIN_MOVING_SPEED_KMH && step >= MIN_STEP_METERS && step <= MAX_STEP_METERS) {
                distanceMeters += step
            }
        }
        lastFix = fix
        maxSpeedKmh = max(maxSpeedKmh, fix.speedKmh)
        stats = TripStats(
            distanceMeters = distanceMeters,
            maxSpeedKmh = maxSpeedKmh,
            elapsedMillis = (fix.timestamp - start).coerceAtLeast(0L),
        )
        return stats
    }

    companion object {
        private const val MIN_MOVING_SPEED_KMH = 1f
        private const val MIN_STEP_METERS = 0.3
        private const val MAX_STEP_METERS = 500.0
        private const val EARTH_RADIUS_METERS = 6_371_000.0

        fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).let { it * it } +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).let { it * it }
            return 2 * EARTH_RADIUS_METERS * asin(min(1.0, sqrt(a)))
        }
    }
}
