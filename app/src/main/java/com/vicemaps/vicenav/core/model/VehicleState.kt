package com.vicemaps.vicenav.core.model

/**
 * One normalized location fix shared by every tracker (GPS or simulated) and every consumer
 * (phone HUD, map controller, future Android Auto renderer).
 */
data class VehicleState(
    val lat: Double,
    val lon: Double,
    val speedKmh: Float,
    val bearing: Float,
    val accuracy: Float,
    val timestamp: Long,
) {
    val speedMetersPerSecond: Float
        get() = speedKmh / 3.6f
}
