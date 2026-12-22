package com.vicemaps.vicenav.ui.drive

import com.vicemaps.vicenav.config.SavedPlaceKind
import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.routing.model.LaneInfo
import com.vicemaps.vicenav.routing.model.RouteResult
import com.vicemaps.vicenav.routing.TravelMode
import com.vicemaps.vicenav.routing.model.RouteStep
import com.vicemaps.vicenav.search.PlaceSuggestion
import com.vicemaps.vicenav.search.QuickSearchCategory
import com.vicemaps.vicenav.navigation.SpeedCameraAlert
import com.vicemaps.vicenav.routing.ElevationProfile
import com.vicemaps.vicenav.routing.WeatherForecast
import com.vicemaps.vicenav.search.OpeningHours
import com.vicemaps.vicenav.trips.TripRecord
import java.time.LocalDateTime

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
        /** True while picking an intermediate stop for the current RoutePreview or active navigation. */
        val addStopMode: Boolean = false,
        /** True when adding a stop / searching along the route during active guidance. */
        val addStopDuringNavigation: Boolean = false,
        /** Non-null while picking an address for Home or Work. */
        val savedPlacePickerKind: SavedPlaceKind? = null,
        /** When true, suggestions are ordered by straight-line distance from the vehicle. */
        val sortByDistance: Boolean = false,
        /** When true, search results are displayed as tappable pins on the map instead of a dropdown list. */
        val showResultsOnMap: Boolean = false,
        /** Category keywords offered while typing ("ris" → "Ristorante"), searched nearby on tap. */
        val categorySuggestions: List<String> = emptyList(),
        /** Point the current results were searched around (the vehicle or the area shown on the map). */
        val searchAnchor: GeoPoint? = null,
        /** "Aperto ora" filter: only places whose opening hours say they are open now. */
        val openNowOnly: Boolean = false,
        /** Picking a result replaces the navigation destination (parking near the destination). */
        val parkingForDestination: Boolean = false,
    ) : NavigationUiState {
        /** Results shown in the list and as pins, after the "Aperto ora" filter. */
        fun visibleSuggestions(now: LocalDateTime = LocalDateTime.now()): List<PlaceSuggestion> =
            if (!openNowOnly) {
                suggestions
            } else {
                suggestions.filter { OpeningHours.statusAt(it.openingHours, now)?.isOpen == true }
            }
    }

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
        /** True when the camera frames the whole route instead of the destination landing view. */
        val isOverviewMode: Boolean = false,
        /** Forecast at the destination for the arrival hour (Open-Meteo). */
        val weather: WeatherForecast? = null,
        /** Climb and descent of the selected route, for walking and cycling. */
        val elevation: ElevationProfile? = null,
        /** No position yet: the route is computed by itself as soon as the first fix arrives. */
        val waitingForPosition: Boolean = false,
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
        /** Next speed camera ahead within warning range. */
        val speedCamera: SpeedCameraAlert? = null,
        /** A faster route found while driving, waiting for "USA" / "NO". */
        val fasterRoute: FasterRouteOffer? = null,
        /** Near the destination by car: offer parkings around it. */
        val showParkingSuggestion: Boolean = false,
        /** The user already picked a parking (or the destination is one): stop offering. */
        val parkingHandled: Boolean = false,
    ) : NavigationUiState

    /** Vehicle reached destination. */
    data class Arrived(
        val destination: PlaceSuggestion,
        val arrivalSideHint: String? = null,
        /** The trip just completed, for the summary. */
        val trip: TripRecord? = null,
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

/** Geometry + option index for a tappable alternative route drawn beneath the selected route. */
data class AlternativeRouteOverlay(
    val routeIndex: Int,
    val points: List<GeoPoint>,
)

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
    /** Alternative routes drawn as muted tappable lines under the selected route in RoutePreview. */
    val alternatives: List<AlternativeRouteOverlay> = emptyList(),
)

/** Faster route offered during guidance: [savingSeconds] less than the current one. */
data class FasterRouteOffer(
    val route: RouteResult,
    val savingSeconds: Int,
)
