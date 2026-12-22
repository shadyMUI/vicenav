package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.map.RouteGeometry
import com.vicemaps.vicenav.routing.model.RouteResult
import kotlin.math.max

/**
 * Decides whether a freshly computed route is worth offering instead of the one being driven:
 * it must save at least [MIN_SAVING_SECONDS] and [MIN_SAVING_FRACTION] of the remaining time,
 * and really be a different road (at least [MIN_DIFFERENT_METERS] of it off the current route,
 * whatever the length of the trip). Projects many points: call it off the main thread.
 */
object FasterRouteDecider {
    const val MIN_SAVING_SECONDS = 120.0
    const val MIN_SAVING_FRACTION = 0.08
    const val MIN_DIFFERENT_METERS = 1_000.0
    private const val SHARED_TOLERANCE_METERS = 30.0
    private const val SAMPLE_SPACING_METERS = 250.0
    private const val MIN_SAMPLES = 60
    private const val MAX_SAMPLES = 400

    /** Seconds saved by [candidate], or `null` when it should not be offered. */
    fun savingSeconds(
        remainingSeconds: Double,
        remainingRoute: List<GeoPoint>,
        candidate: RouteResult,
    ): Int? {
        val saving = remainingSeconds - candidate.totalDurationSeconds
        if (saving < max(MIN_SAVING_SECONDS, remainingSeconds * MIN_SAVING_FRACTION)) return null
        if (remainingRoute.size >= 2) {
            val different = (1.0 - sharedFraction(candidate.coordinates, remainingRoute)) * candidate.totalDistanceMeters
            if (different < MIN_DIFFERENT_METERS) return null
        }
        return saving.toInt()
    }

    /** Share of [candidate] (sampled) lying within 30 m of [current]. */
    internal fun sharedFraction(candidate: List<GeoPoint>, current: List<GeoPoint>): Double {
        if (candidate.size < 2 || current.size < 2) return 0.0
        val geometry = RouteGeometry(current, closed = false)
        val length = candidate.zipWithNext().sumOf { (a, b) -> a.distanceTo(b) }
        val count = (length / SAMPLE_SPACING_METERS).toInt().coerceIn(MIN_SAMPLES, MAX_SAMPLES)
        val samples = ElevationRepository.sample(candidate, count)
        val shared = samples.count { geometry.project(it.lat, it.lon).offsetMeters <= SHARED_TOLERANCE_METERS }
        return shared.toDouble() / samples.size
    }
}
