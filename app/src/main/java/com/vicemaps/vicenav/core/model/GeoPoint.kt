package com.vicemaps.vicenav.core.model

import kotlinx.serialization.Serializable
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A plain WGS84 coordinate, independent of any map SDK.
 */
@Serializable
data class GeoPoint(val lat: Double, val lon: Double) {
    /** Great-circle distance in meters (haversine). */
    fun distanceTo(other: GeoPoint): Double {
        val dLat = Math.toRadians(other.lat - lat)
        val dLon = Math.toRadians(other.lon - lon)
        val a = sin(dLat / 2).let { it * it } +
            cos(Math.toRadians(lat)) * cos(Math.toRadians(other.lat)) * sin(dLon / 2).let { it * it }
        return 2 * EARTH_RADIUS_METERS * asin(min(1.0, sqrt(a)))
    }

    private companion object {
        const val EARTH_RADIUS_METERS = 6_371_000.0
    }
}
