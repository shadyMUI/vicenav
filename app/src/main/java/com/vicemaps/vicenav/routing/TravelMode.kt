package com.vicemaps.vicenav.routing

import kotlinx.serialization.Serializable

/**
 * Travel profile used to compute routes and guidance.
 *
 * [CAR], [FOOT] and [BIKE] use the matching OSRM demo profile; [TRANSIT] is served by
 * [TransitRouteProvider] (Transitous).
 */
@Serializable
enum class TravelMode(
    val label: String,
    val chipLabel: String,
    val osrmProfile: String = "",
) {
    CAR("Auto", "Auto", "driving"),
    TRANSIT("Mezzi pubblici", "Mezzi"),
    FOOT("A piedi", "Piedi", "foot"),
    BIKE("Bici", "Bici", "bike"),
}
