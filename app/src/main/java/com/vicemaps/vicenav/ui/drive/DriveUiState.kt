package com.vicemaps.vicenav.ui.drive

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.i18n.AppLanguage
import com.vicemaps.vicenav.trips.TripRecord
import com.vicemaps.vicenav.config.MapLayerMode
import com.vicemaps.vicenav.config.RecentDestination
import com.vicemaps.vicenav.config.ResumableTrip
import com.vicemaps.vicenav.config.SavedPlace
import com.vicemaps.vicenav.config.ThemeMode
import com.vicemaps.vicenav.config.VoiceGuidanceMode
import com.vicemaps.vicenav.core.model.ThemeConfig
import com.vicemaps.vicenav.core.model.TripStats
import com.vicemaps.vicenav.core.model.VehicleState
import com.vicemaps.vicenav.map.CameraSwitchPlan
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
    /** Locally saved Home, Work and favorite places. */
    val savedPlaces: List<SavedPlace> = emptyList(),
    /** Selected map base/overlay layer (Standard, Satellite, Transit, Bike). */
    val mapLayerMode: MapLayerMode = MapLayerMode.DEFAULT,
    /** Posted speed limit (km/h) at the vehicle's current position during car guidance. */
    val speedLimitKmh: Int? = null,
    /** Pink route line and markers to draw on the map. */
    val routeOverlay: RouteOverlay? = null,
    val vehicle: VehicleState? = null,
    val stats: TripStats = TripStats(),
    val isMockMode: Boolean = false,
    /** True once the saved settings (GPS or SIM mode...) have been applied at startup. */
    val settingsLoaded: Boolean = false,
    /** Buildings at real height in 3D. */
    val buildings3d: Boolean = true,
    /** Guided trips, newest first. */
    val trips: List<TripRecord> = emptyList(),
    /** Trip history screen open. */
    val tripHistoryOpen: Boolean = false,
    /** Interface and voice language. */
    val language: AppLanguage = AppLanguage.SYSTEM,
    /** Speed cameras along the active route, drawn on the map. */
    val speedCameras: List<GeoPoint> = emptyList(),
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
    /** Photos, info and reviews for the selected POI (null while loading). */
    val poiDetails: PoiDetails? = null,
    /** Travel profile used for new routes (persisted, default car). */
    val travelMode: TravelMode = TravelMode.CAR,
    /** Car route filters (persisted): avoid toll roads / motorways. */
    val avoidTolls: Boolean = false,
    val avoidMotorways: Boolean = false,
    /** Whether the cinematic camera flight on search is enabled (persisted, default ON). */
    val cameraSwitchAnimation: Boolean = true,
    /** One-shot camera switch request consumed by MapPanel; seq changes on every new request. */
    val cameraSwitch: CameraSwitchRequest? = null,
    /** Incremented to frame search result pins and the user position on the map. */
    val searchResultsFrameSeq: Int = 0,
    /** Volume of the spoken instructions, 0..1. */
    val voiceVolume: Float = 1f,
    /** Texts searched last, newest first. */
    val recentSearches: List<String> = emptyList(),
    /** Guidance interrupted when the app was closed, offered again at startup. */
    val resumableTrip: ResumableTrip? = null,
    /** Guiding with the real GPS, but no usable position is arriving (tunnel, garage...). */
    val gpsSignalLost: Boolean = false,
    /** Precise location allowed; approximate positions are not enough for guidance. */
    val hasPreciseLocation: Boolean = false,
    /** Short message shown for a few seconds, already in the app language. */
    val notice: String? = null,
    /** Non-null while the offline maps download screen is open. */
    val offline: OfflineUiState? = null,
) {
    val themeConfig: ThemeConfig?
        get() = theme?.config

    /** A position source is available (simulation, or GPS with permission). */
    val isDriving: Boolean
        get() = isMockMode || hasLocationPermission
}

/** Monotonic camera animation request handed from DriveViewModel to MapPanel. */
data class CameraSwitchRequest(
    val seq: Int,
    val plan: CameraSwitchPlan,
)
