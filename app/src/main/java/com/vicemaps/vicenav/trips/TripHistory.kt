package com.vicemaps.vicenav.trips

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.routing.TravelMode
import kotlinx.serialization.Serializable

/**
 * One completed (or abandoned) guided trip, stored only on the phone.
 *
 * @property arrived true when the destination was reached, false when guidance was stopped early
 * @property simulated true for trips driven by the SIM mode
 */
@Serializable
data class TripRecord(
    val id: String,
    val startedAtMillis: Long,
    val endedAtMillis: Long,
    val destinationTitle: String,
    val destinationSubtitle: String = "",
    val destination: GeoPoint,
    val distanceMeters: Double,
    val maxSpeedKmh: Float = 0f,
    val mode: TravelMode = TravelMode.CAR,
    val arrived: Boolean = true,
    val simulated: Boolean = false,
) {
    val durationSeconds: Long get() = ((endedAtMillis - startedAtMillis) / 1000L).coerceAtLeast(0L)

    val averageSpeedKmh: Double
        get() = if (durationSeconds > 0) distanceMeters / durationSeconds * 3.6 else 0.0
}

/** Totals shown at the top of the trip history. */
data class TripTotals(
    val trips: Int,
    val distanceMeters: Double,
    val durationSeconds: Long,
    val places: Int,
)

object TripHistory {
    const val MAX_TRIPS = 200

    /** Guidance shorter than this (and not ending at the destination) is not worth keeping. */
    const val MIN_RECORD_METERS = 100.0

    fun shouldRecord(distanceMeters: Double, arrived: Boolean): Boolean =
        arrived || distanceMeters >= MIN_RECORD_METERS

    /** Newest first, at most [MAX_TRIPS]. */
    fun add(history: List<TripRecord>, record: TripRecord): List<TripRecord> =
        (listOf(record) + history.filterNot { it.id == record.id }).take(MAX_TRIPS)

    fun remove(history: List<TripRecord>, id: String): List<TripRecord> = history.filterNot { it.id == id }

    fun totals(history: List<TripRecord>): TripTotals = TripTotals(
        trips = history.size,
        distanceMeters = history.sumOf { it.distanceMeters },
        durationSeconds = history.sumOf { it.durationSeconds },
        places = history.map { it.destinationTitle.trim().lowercase() }.distinct().size,
    )
}
