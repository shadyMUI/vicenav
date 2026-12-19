package com.vicemaps.vicenav.navigation

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** Snapshot shown in the persistent notification and in the home-screen widget. */
data class ActiveNavigation(
    val destinationTitle: String,
    val instruction: String,
    val distanceText: String,
    val remainingDistanceMeters: Double,
    val remainingDurationSeconds: Double,
)

/** Single source of truth for navigation status shared by the service, the widget and the app. */
object NavigationStatusBus {
    val active = MutableStateFlow<ActiveNavigation?>(null)

    /** Emits when the user taps "Esci" on the ongoing navigation notification. */
    val stopRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
}
