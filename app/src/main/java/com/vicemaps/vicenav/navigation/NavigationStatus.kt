package com.vicemaps.vicenav.navigation

import com.vicemaps.vicenav.i18n.L10n
import com.vicemaps.vicenav.ui.components.formatArrivalClock
import com.vicemaps.vicenav.ui.components.formatDistance
import com.vicemaps.vicenav.ui.components.formatTravelTime
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** Snapshot shown in the persistent notification and in the home-screen widget. */
data class ActiveNavigation(
    val destinationTitle: String,
    val instruction: String,
    val distanceText: String,
    val remainingDistanceMeters: Double,
    val remainingDurationSeconds: Double,
    /** Arrival time shown in the app ("17:42"); null computes it from the remaining time. */
    val arrivalClock: String? = null,
) {
    /** "Arrivo 17:42 • 14 min • 5,2 km" */
    fun arrivalLine(): String = listOf(
        L10n.f("Arrivo {0}", arrivalClock ?: formatArrivalClock(remainingDurationSeconds)),
        formatTravelTime(remainingDurationSeconds),
        formatDistance(remainingDistanceMeters),
    ).joinToString(" • ")

    /** Collapsed notification: distance to the maneuver, then what to do there. */
    fun maneuverLine(): String = "$distanceText • $instruction"

    /** Expanded notification, in the order things happen: next maneuver, then the arrival. */
    fun expandedText(): String = maneuverLine() + "\n" + arrivalLine()
}

/** Single source of truth for navigation status shared by the service, the widget and the app. */
object NavigationStatusBus {
    val active = MutableStateFlow<ActiveNavigation?>(null)

    /** Emits when the user taps "Esci" on the ongoing navigation notification. */
    val stopRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
}
