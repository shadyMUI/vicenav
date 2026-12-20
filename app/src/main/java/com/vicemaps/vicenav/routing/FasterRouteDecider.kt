package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.map.RouteGeometry
import com.vicemaps.vicenav.routing.model.RouteResult
import kotlin.math.max

/**
 * Decides whether a freshly computed route is worth offering instead of the one being driven:
 * it must save at least [MIN_SAVING_SECONDS] and [MIN_SAVING_FRACTION] of the remaining time,
 * and really be a different road (less than [MAX_SHARED_FRACTION] of it on the current route).
 */
object FasterRouteDecider {
    const val MIN_SAVING_SECONDS = 120.0
    const val MIN_SAVING_FRACTION = 0.08
    const val MAX_SHARED_FRACTION = 0.8
    private const val SHARED_TOLERANCE_METERS = 30.0
    private const val SAMPLE_COUNT = 60

    /** Seconds saved by [candidate], or `null` when it should not be offered. */
    fun savingSeconds(
        remainingSeconds: Double,
        remainingRoute: List<GeoPoint>,
        candidate: RouteResult,
    ): Int? {
        val saving = remainingSeconds - candidate.totalDurationSeconds
        if (saving < max(MIN_SAVING_SECONDS, remainingSeconds * MIN_SAVING_FRACTION)) return null
        if (remainingRoute.size >= 2 && sharedFraction(candidate.coordinates, remainingRoute) >= MAX_SHARED_FRACTION) {
            return null
        }
        return saving.toInt()
    }

    /** Share of [candidate] (sampled) lying within 30 m of [current]. */
    internal fun sharedFraction(candidate: List<GeoPoint>, current: List<GeoPoint>): Double {
        if (candidate.size < 2 || current.size < 2) return 0.0
        val geometry = RouteGeometry(current, closed = false)
        val samples = ElevationRepository.sample(candidate, SAMPLE_COUNT)
        val shared = samples.count { geometry.project(it.lat, it.lon).offsetMeters <= SHARED_TOLERANCE_METERS }
        return shared.toDouble() / samples.size
    }
}
