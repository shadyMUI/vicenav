package com.vicemaps.vicenav.ui.drive

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.routing.model.LaneInfo
import com.vicemaps.vicenav.routing.model.RouteResult
import com.vicemaps.vicenav.routing.TravelMode
import com.vicemaps.vicenav.routing.model.RouteStep
import com.vicemaps.vicenav.search.PlaceSuggestion
import com.vicemaps.vicenav.search.QuickSearchCategory

/**
 * 5-state UI state machine for the drive screen:
 * Explore -> Searching -> RoutePreview -> Navigating -> Arrived.
 */
sealed interface NavigationUiState {
    /** Default state: free roam, map exploration, search bar and quick POI chips. */
    data object Explore : NavigationUiState

    /** Search dropdown active: live Photon autocomplete, quick category results or recents. */
    data class Searching(
        val query: String = "",
        val activeCategory: QuickSearchCategory? = null,
        val openKeyboard: Boolean = true,
        val isLoading: Boolean = false,
        val suggestions: List<PlaceSuggestion> = emptyList(),
        val noResults: Boolean = false,
        val errorMessage: String? = null,
        /** True while picking an intermediate stop for the current RoutePreview. */
        val addStopMode: Boolean = false,
        /** When true, suggestions are ordered by straight-line distance from the vehicle. */
        val sortByDistance: Boolean = false,
    ) : NavigationUiState

    /**
     * Destination picked: computing OSRM routes (alternatives included), error with retry, or
     * preview ready for "AVVIA". [stops] are intermediate waypoints in visit order.
     */
    data class RoutePreview(
        val destination: PlaceSuggestion,
        val stops: List<PlaceSuggestion> = emptyList(),
        val route: RouteResult? = null,
        /** All routes returned by OSRM, best first; [selectedRouteIndex] points at [route]. */
        val routeOptions: List<RouteResult> = emptyList(),
        val selectedRouteIndex: Int = 0,
        val isLoading: Boolean = false,
        val errorMessage: String? = null,
        /** Travel profile used for this preview (car, transit, foot or bike). */
        val mode: TravelMode = TravelMode.CAR,
    ) : NavigationUiState

    /** Active Turn-by-Turn navigation with turn banner, optional lanes, TTS and off-route rerouting. */
    data class Navigating(
        val destination: PlaceSuggestion,
        val route: RouteResult,
        val currentStep: RouteStep,
        val nextStep: RouteStep? = null,
        val showNextHint: Boolean = false,
        val lanes: List<LaneInfo> = emptyList(),
        val distanceToNextManeuverMeters: Double,
        val remainingDistanceMeters: Double,
        val remainingDurationSeconds: Double,
        val isRerouting: Boolean = false,
        val isOverviewMode: Boolean = false,
        /** Intermediate stops still ahead of the vehicle, used to rebuild the route on reroute. */
        val stops: List<PlaceSuggestion> = emptyList(),
    ) : NavigationUiState

    /** Vehicle reached within 25 m of the destination. */
    data class Arrived(
        val destination: PlaceSuggestion,
    ) : NavigationUiState
}

/** How the pink route line and markers are rendered on the map. */
enum class RouteOverlayMode {
    /** Simulation loop without destination: a window of road ahead of the vehicle (no waypoint dot). */
    LOOP,

    /** Full computed route framed in RoutePreview (with origin + destination markers). */
    PREVIEW,

    /** Active Turn-by-Turn route: remaining road + short faded tail behind cursor + destination marker. */
    ACTIVE,
}

/**
 * Route geometry plus drawing mode handed to [MapPanel].
 */
data class RouteOverlay(
    val points: List<GeoPoint>,
    val mode: RouteOverlayMode,
    val passedTail: List<GeoPoint> = emptyList(),
    val origin: GeoPoint? = null,
    val destination: GeoPoint? = null,
    /** Monotonic id bumped when a brand-new route is loaded or rerouted (for camera framing). */
    val routeVersion: Int = 0,
    /** Alternative routes drawn as muted lines under the selected route in RoutePreview. */
    val alternatives: List<List<GeoPoint>> = emptyList(),
)
