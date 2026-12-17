package com.vicemaps.vicenav.core.model

/**
 * Session statistics for the current drive. All values are computed from normalized fixes.
 */
data class TripStats(
    val distanceMeters: Double = 0.0,
    val maxSpeedKmh: Float = 0f,
    val elapsedMillis: Long = 0L,
) {
    val distanceKm: Double
        get() = distanceMeters / 1000.0

    val averageSpeedKmh: Float
        get() = if (elapsedMillis > 0L) {
            ((distanceMeters / (elapsedMillis / 1000.0)) * 3.6).toFloat()
        } else {
            0f
        }
}
