package com.vicemaps.vicenav.ui.drive

import com.vicemaps.vicenav.config.RecentDestination
import com.vicemaps.vicenav.config.ThemeMode
import com.vicemaps.vicenav.config.VoiceGuidanceMode
import com.vicemaps.vicenav.core.model.ThemeConfig
import com.vicemaps.vicenav.core.model.TripStats
import com.vicemaps.vicenav.core.model.VehicleState
import com.vicemaps.vicenav.map.PoiSelection
import com.vicemaps.vicenav.offline.OfflineRegion
import com.vicemaps.vicenav.routing.TravelMode
import com.vicemaps.vicenav.search.PoiDetails
import com.vicemaps.vicenav.themes.LoadedTheme

/**
 * Immutable snapshot rendered by the drive screen.
 */
data class DriveUiState(
    val theme: LoadedTheme? = null,
    val themeMode: ThemeMode = ThemeMode.AUTO,
    val voiceMode: VoiceGuidanceMode = VoiceGuidanceMode.FULL_VOICE,
    val recentDestinations: List<RecentDestination> = emptyList(),
    /** Pink route line and markers to draw on the map. */
    val routeOverlay: RouteOverlay? = null,
    val vehicle: VehicleState? = null,
    val stats: TripStats = TripStats(),
    val isMockMode: Boolean = false,
    val isTracking: Boolean = false,
    val isFollowingCamera: Boolean = true,
    val hasLocationPermission: Boolean = false,
    val navigation: NavigationUiState = NavigationUiState.Explore,
    /** Incremented when the user taps the north compass to animate bearing back to 0°. */
    val northResetSeq: Int = 0,
    /** Incremented when overview mode is toggled on to frame the remaining route. */
    val overviewSeq: Int = 0,
    /** Whether real OpenStreetMap POI icons are shown on the map (persisted, default ON). */
    val poiIconsEnabled: Boolean = true,
    /** POI currently highlighted in Explore by tapping its map icon, if any. */
    val selectedPoi: PoiSelection? = null,
    /** Incremented each time a POI is tapped so the camera glides onto it. */
    val poiFocusSeq: Int = 0,
    /** Optional phone / website / opening hours read from OSM for the selected POI. */
    val poiDetails: PoiDetails? = null,
    /** Travel profile used for new routes (persisted, default car). */
    val travelMode: TravelMode = TravelMode.CAR,
    /** Car route filters (persisted): avoid toll roads / motorways. */
    val avoidTolls: Boolean = false,
    val avoidMotorways: Boolean = false,
    /** Non-null while the offline maps download screen is open. */
    val offline: OfflineUiState? = null,
) {
    val themeConfig: ThemeConfig?
        get() = theme?.config

    /** A position source is available (simulation, or GPS with permission). */
    val isDriving: Boolean
        get() = isMockMode || hasLocationPermission
}
