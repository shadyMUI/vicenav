package com.vicemaps.vicenav.ui.drive

import android.app.Application
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vicemaps.vicenav.config.RecentDestination
import com.vicemaps.vicenav.config.SettingsRepository
import com.vicemaps.vicenav.config.ThemeMode
import com.vicemaps.vicenav.config.VoiceGuidanceMode
import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.core.model.TripStats
import com.vicemaps.vicenav.core.model.VehicleState
import com.vicemaps.vicenav.location.DeviceHeadingTracker
import com.vicemaps.vicenav.location.GpsLocationTracker
import com.vicemaps.vicenav.location.LocationTracker
import com.vicemaps.vicenav.location.MockDriveTracker
import com.vicemaps.vicenav.location.MockRoute
import com.vicemaps.vicenav.location.TripTracker
import com.vicemaps.vicenav.map.MapController
import com.vicemaps.vicenav.map.PoiSelection
import com.vicemaps.vicenav.map.RouteGeometry
import com.vicemaps.vicenav.navigation.ActiveNavigation
import com.vicemaps.vicenav.navigation.ItalianManeuverFormatter
import com.vicemaps.vicenav.navigation.NavigationEngine
import com.vicemaps.vicenav.navigation.NavigationService
import com.vicemaps.vicenav.navigation.NavigationStatusBus
import com.vicemaps.vicenav.navigation.VoiceGuidanceManager
import com.vicemaps.vicenav.offline.OfflineMapDownloader
import com.vicemaps.vicenav.offline.OfflineRegionStore
import com.vicemaps.vicenav.routing.OsrmRouteProvider
import com.vicemaps.vicenav.routing.RouteProvider
import com.vicemaps.vicenav.routing.RoutingException
import com.vicemaps.vicenav.routing.TransitRouteProvider
import com.vicemaps.vicenav.routing.TravelMode
import com.vicemaps.vicenav.routing.ValhallaRouteProvider
import com.vicemaps.vicenav.routing.model.RouteResult
import com.vicemaps.vicenav.routing.model.RouteStep
import com.vicemaps.vicenav.search.GeocodingRepository
import com.vicemaps.vicenav.search.OsmDetailsRepository
import com.vicemaps.vicenav.search.PlaceSuggestion
import com.vicemaps.vicenav.search.PoiEnrichmentRepository
import com.vicemaps.vicenav.search.PoiDetails
import com.vicemaps.vicenav.search.QuickSearchCategory
import com.vicemaps.vicenav.themes.LoadedTheme
import com.vicemaps.vicenav.themes.ThemeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale

/**
 * Owns the drive session: active [LocationTracker] (GPS or simulation), trip stats, destination
 * search + recents, OSRM routing, Turn-by-Turn [NavigationEngine], [VoiceGuidanceManager] and
 * [MapController]. Completely decoupled from Compose / MapView for future Android Auto reuse.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class DriveViewModel(application: Application) : AndroidViewModel(application) {
    private val settingsRepository = SettingsRepository(application)
    private val themeRepository = ThemeRepository(application)
    private val geocoder = GeocodingRepository()
    private val osmDetails = OsmDetailsRepository()
    private val poiEnrichment = PoiEnrichmentRepository()
    private val routeProvider: RouteProvider = OsrmRouteProvider()
    private val transitProvider: RouteProvider = TransitRouteProvider()
    private val valhallaProvider = ValhallaRouteProvider()
    private val voiceGuidance = VoiceGuidanceManager(application)
    private val deviceHeadingTracker = DeviceHeadingTracker(application)
    private val tripTracker = TripTracker()
    private val mockRoute = MockRoute.SouthBeachLoop
    private val loopOverlay = RouteOverlay(points = mockRoute.points, mode = RouteOverlayMode.LOOP)
    private var themes: Map<String, LoadedTheme> = emptyMap()

    val mapController = MapController()

    private val _uiState = MutableStateFlow(DriveUiState())
    val uiState: StateFlow<DriveUiState> = _uiState.asStateFlow()

    private val activeTracker = MutableStateFlow<LocationTracker?>(null)
    private var gpsTracker: GpsLocationTracker? = null
    private var hostStarted = false
    private var initialized = false
    private var navigationServiceStarted = false

    private val queryFlow = MutableStateFlow("")
    private var categorySearchJob: Job? = null
    private var routingJob: Job? = null
    private var reverseGeocodeJob: Job? = null
    private var rerouteJob: Job? = null
    private var poiDetailsJob: Job? = null
    private var offlineJob: Job? = null
    private var navigationEngine: NavigationEngine? = null
    private var routeVersionCounter = 0
    /** Snapshot of the RoutePreview kept while the user picks an intermediate stop. */
    private var previewSnapshot: NavigationUiState.RoutePreview? = null

    /** True while the simulated vehicle drives a searched route instead of the loop. */
    private var simulationOnSearchedRoute = false

    init {
        viewModelScope.launch {
            val settings = settingsRepository.settings.first()
            themes = loadThemes()
            voiceGuidance.setVoiceMode(settings.voiceMode)
            _uiState.update {
                it.copy(
                    theme = resolveTheme(settings.themeMode),
                    themeMode = settings.themeMode,
                    voiceMode = settings.voiceMode,
                    travelMode = settings.travelMode,
                    avoidTolls = settings.avoidTolls,
                    avoidMotorways = settings.avoidMotorways,
                    recentDestinations = settings.recentDestinations,
                    isMockMode = settings.mockMode,
                    poiIconsEnabled = settings.poiIconsEnabled,
                    routeOverlay = if (settings.mockMode) loopOverlay else null,
                )
            }
            initialized = true
            refreshTracking()

            // AUTO mode follows the clock: re-check once a minute.
            while (isActive) {
                delay(AUTO_THEME_CHECK_MILLIS)
                if (_uiState.value.themeMode == ThemeMode.AUTO) applyThemeMode(ThemeMode.AUTO)
            }
        }

        viewModelScope.launch {
            _uiState.collect(::publishNavigationStatus)
        }

        viewModelScope.launch {
            activeTracker
                .flatMapLatest { tracker -> tracker?.fixes ?: flowOf(null) }
                .filterNotNull()
                .collect(::onFix)
        }

        viewModelScope.launch {
            activeTracker
                .flatMapLatest { tracker -> tracker?.isRunning ?: flowOf(false) }
                .collect { running ->
                    _uiState.update { it.copy(isTracking = running) }
                }
        }

        viewModelScope.launch {
            mapController.isFollowing.collect { following ->
                _uiState.update { it.copy(isFollowingCamera = following) }
            }
        }

        viewModelScope.launch {
            deviceHeadingTracker.headingDeg.collect { syncDeviceHeading() }
        }

        viewModelScope.launch {
            queryFlow
                .debounce(SEARCH_DEBOUNCE_MILLIS)
                .collectLatest { query ->
                    val searching = _uiState.value.navigation as? NavigationUiState.Searching ?: return@collectLatest
                    if (searching.activeCategory != null) return@collectLatest
                    runSearch(query.trim())
                }
        }
    }

    override fun onCleared() {
        super.onCleared()
        NavigationStatusBus.active.value = null
        NavigationService.stop(getApplication())
        offlineJob?.cancel()
        deviceHeadingTracker.stop()
        activeTracker.value?.stop()
        voiceGuidance.shutdown()
    }

    /** Forwarded from the host lifecycle ON_START. */
    fun onHostStarted() {
        hostStarted = true
        deviceHeadingTracker.start()
        refreshTracking()
    }

    /** Forwarded from the host lifecycle ON_STOP. Guidance keeps running in background. */
    fun onHostStopped() {
        hostStarted = false
        deviceHeadingTracker.stop()
        if (!isNavigating()) activeTracker.value?.stop()
    }

    private fun isNavigating(): Boolean = _uiState.value.navigation is NavigationUiState.Navigating

    fun setLocationPermission(granted: Boolean) {
        if (_uiState.value.hasLocationPermission == granted) return
        _uiState.update { it.copy(hasLocationPermission = granted) }
        refreshTracking()
    }

    fun setMockMode(enabled: Boolean) {
        if (_uiState.value.isMockMode == enabled) return
        endNavigation(resumeLoop = false)
        _uiState.update {
            it.copy(
                isMockMode = enabled,
                routeOverlay = if (enabled) loopOverlay else null,
            )
        }
        viewModelScope.launch {
            settingsRepository.update { it.copy(mockMode = enabled) }
        }
        refreshTracking()
    }

    fun setThemeMode(mode: ThemeMode) {
        if (_uiState.value.themeMode == mode) return
        applyThemeMode(mode)
        viewModelScope.launch {
            settingsRepository.update { it.copy(themeMode = mode) }
        }
    }

    fun setVoiceMode(mode: VoiceGuidanceMode) {
        if (_uiState.value.voiceMode == mode) return
        voiceGuidance.setVoiceMode(mode)
        _uiState.update { it.copy(voiceMode = mode) }
        viewModelScope.launch {
            settingsRepository.update { it.copy(voiceMode = mode) }
        }
    }

    fun cycleVoiceMode() {
        val next = when (_uiState.value.voiceMode) {
            VoiceGuidanceMode.FULL_VOICE -> VoiceGuidanceMode.ALERTS_ONLY
            VoiceGuidanceMode.ALERTS_ONLY -> VoiceGuidanceMode.MUTED
            VoiceGuidanceMode.MUTED -> VoiceGuidanceMode.FULL_VOICE
        }
        setVoiceMode(next)
    }

    /** Switches travel profile (car, transit, foot, bike); recomputes the current preview. */
    fun setTravelMode(mode: TravelMode) {
        if (_uiState.value.travelMode == mode) return
        _uiState.update { it.copy(travelMode = mode) }
        viewModelScope.launch {
            settingsRepository.update { it.copy(travelMode = mode) }
        }
        val preview = _uiState.value.navigation as? NavigationUiState.RoutePreview ?: return
        val start = currentVehiclePoint() ?: preview.route?.coordinates?.first() ?: return
        requestRoutes(start, preview.destination, preview.stops, mode)
    }

    /** Toggles the "Evita pedaggi" car filter and recomputes the current preview. */
    fun toggleAvoidTolls() {
        setAvoidTolls(!_uiState.value.avoidTolls)
    }

    fun setAvoidTolls(enabled: Boolean) {
        if (_uiState.value.avoidTolls == enabled) return
        _uiState.update { it.copy(avoidTolls = enabled) }
        viewModelScope.launch {
            settingsRepository.update { it.copy(avoidTolls = enabled) }
        }
        refreshPreviewForFilters()
    }

    /** Toggles the "Evita autostrade" car filter and recomputes the current preview. */
    fun toggleAvoidMotorways() {
        setAvoidMotorways(!_uiState.value.avoidMotorways)
    }

    fun setAvoidMotorways(enabled: Boolean) {
        if (_uiState.value.avoidMotorways == enabled) return
        _uiState.update { it.copy(avoidMotorways = enabled) }
        viewModelScope.launch {
            settingsRepository.update { it.copy(avoidMotorways = enabled) }
        }
        refreshPreviewForFilters()
    }

    private fun refreshPreviewForFilters() {
        val preview = _uiState.value.navigation as? NavigationUiState.RoutePreview ?: return
        if (preview.mode != TravelMode.CAR || preview.isLoading) return
        val start = currentVehiclePoint() ?: preview.route?.coordinates?.first() ?: return
        requestRoutes(start, preview.destination, preview.stops, preview.mode)
    }

    fun setPoiIconsEnabled(enabled: Boolean) {
        if (_uiState.value.poiIconsEnabled == enabled) return
        if (!enabled) poiDetailsJob?.cancel()
        _uiState.update {
            it.copy(
                poiIconsEnabled = enabled,
                selectedPoi = if (enabled) it.selectedPoi else null,
                poiDetails = if (enabled) it.poiDetails else null,
            )
        }
        viewModelScope.launch {
            settingsRepository.update { it.copy(poiIconsEnabled = enabled) }
        }
    }

    // region POI selection

    fun onPoiSelected(poi: PoiSelection) {
        val state = _uiState.value
        if (!state.poiIconsEnabled || state.navigation !is NavigationUiState.Explore) return
        poiDetailsJob?.cancel()
        _uiState.update {
            it.copy(
                selectedPoi = poi,
                poiFocusSeq = it.poiFocusSeq + 1,
                poiDetails = null,
            )
        }
        poiDetailsJob = viewModelScope.launch {
            val details: PoiDetails = runCatching {
                coroutineScope {
                    val osmDeferred = async {
                        runCatching { osmDetails.detailsFor(poi.location, poi.name) }.getOrNull()
                    }
                    val enrichmentDeferred = async {
                        runCatching { poiEnrichment.enrich(poi.location, poi.name) }.getOrNull()
                    }
                    val base = osmDeferred.await()
                    val enriched = enrichmentDeferred.await()
                    when {
                        base == null && enriched == null -> PoiDetails()
                        base == null -> enriched!!
                        enriched == null -> base
                        else -> base.merge(enriched)
                    }
                }
            }.getOrNull() ?: PoiDetails()
            _uiState.update { current ->
                if (current.selectedPoi == poi) current.copy(poiDetails = details) else current
            }
        }
    }

    fun clearPoiSelection() {
        poiDetailsJob?.cancel()
        poiDetailsJob = null
        if (_uiState.value.selectedPoi == null && _uiState.value.poiDetails == null) return
        _uiState.update { it.copy(selectedPoi = null, poiDetails = null) }
    }

    /** "INDICAZIONI" on the POI mini-card: plans an OSRM route straight to the selected POI. */
    fun navigateToSelectedPoi() {
        val state = _uiState.value
        val poi = state.selectedPoi ?: return
        if (state.navigation !is NavigationUiState.Explore) return
        selectDestination(
            PlaceSuggestion(
                id = "poi-${poi.location.lat}-${poi.location.lon}",
                title = poi.name,
                subtitle = poi.categoryLabel,
                location = poi.location,
                distanceMeters = currentPosition().distanceTo(poi.location),
            ),
        )
    }

    // endregion

    fun onUserGesture() {
        mapController.onUserGesture()
    }

    fun recenterCamera() {
        _uiState.update { state ->
            val nav = state.navigation
            if (nav is NavigationUiState.Navigating && nav.isOverviewMode) {
                state.copy(navigation = nav.copy(isOverviewMode = false))
            } else {
                state
            }
        }
        mapController.recenter()
    }

    fun resetNorth() {
        mapController.onUserGesture()
        _uiState.update { it.copy(northResetSeq = it.northResetSeq + 1) }
    }

    fun toggleOverviewMode() {
        val nav = _uiState.value.navigation as? NavigationUiState.Navigating ?: return
        val enableOverview = !nav.isOverviewMode
        if (enableOverview) {
            mapController.onUserGesture()
            _uiState.update {
                it.copy(
                    navigation = nav.copy(isOverviewMode = true),
                    overviewSeq = it.overviewSeq + 1,
                )
            }
        } else {
            _uiState.update { it.copy(navigation = nav.copy(isOverviewMode = false)) }
            mapController.recenter()
        }
    }

    // region Offline maps

    fun openOfflineMaps() {
        offlineJob?.cancel()
        offlineJob = null
        val regions = OfflineRegionStore.load(getApplication())
        _uiState.update {
            it.copy(
                offline = OfflineUiState(regions = regions),
                selectedPoi = null,
                poiDetails = null,
            )
        }
    }

    fun closeOfflineMaps() {
        offlineJob?.cancel()
        offlineJob = null
        _uiState.update { it.copy(offline = null) }
    }

    fun setOfflineRadius(radiusKm: Float) {
        val clamped = radiusKm.coerceIn(
            OfflineMapDownloader.MIN_RADIUS_KM,
            OfflineMapDownloader.MAX_RADIUS_KM,
        )
        _uiState.update { state ->
            state.copy(offline = state.offline?.copy(radiusKm = clamped, error = null))
        }
    }

    fun downloadOfflineArea(center: GeoPoint) {
        val offline = _uiState.value.offline ?: return
        if (offline.downloading) return
        val radiusKm = offline.radiusKm.toDouble()
        val total = OfflineMapDownloader.estimateTileCount(center, radiusKm)
        offlineJob?.cancel()
        offlineJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    offline = state.offline?.copy(
                        downloading = true,
                        downloadedTiles = 0,
                        totalTiles = total,
                        error = null,
                    ),
                )
            }
            try {
                OfflineMapDownloader.download(getApplication(), center, radiusKm) { done, all ->
                    _uiState.update { state ->
                        state.copy(
                            offline = state.offline?.copy(downloadedTiles = done, totalTiles = all),
                        )
                    }
                }
                val regions = OfflineRegionStore.load(getApplication())
                _uiState.update { state ->
                    state.copy(offline = state.offline?.copy(downloading = false, regions = regions))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _uiState.update { state ->
                    state.copy(
                        offline = state.offline?.copy(
                            downloading = false,
                            error = "Download non riuscito. Controlla la connessione.",
                        ),
                    )
                }
            }
        }
    }

    fun deleteOfflineRegion(id: String) {
        offlineJob?.cancel()
        offlineJob = null
        val regions = OfflineRegionStore.remove(getApplication(), id)
        _uiState.update { state ->
            state.copy(offline = state.offline?.copy(regions = regions, downloading = false))
        }
        viewModelScope.launch(Dispatchers.IO) {
            OfflineMapDownloader.pruneCache(getApplication(), regions)
        }
    }

    // endregion

    // region Search & recents

    fun openSearch(openKeyboard: Boolean = true) {
        categorySearchJob?.cancel()
        queryFlow.value = ""
        previewSnapshot = null
        _uiState.update {
            it.copy(
                navigation = NavigationUiState.Searching(
                    query = "",
                    openKeyboard = openKeyboard,
                ),
                selectedPoi = null,
                poiDetails = null,
            )
        }
    }

    fun closeSearch() {
        categorySearchJob?.cancel()
        queryFlow.value = ""
        val searching = _uiState.value.navigation as? NavigationUiState.Searching
        val snapshot = previewSnapshot
        if (searching?.addStopMode == true && snapshot != null) {
            _uiState.update { it.copy(navigation = snapshot) }
        } else {
            _uiState.update { it.copy(navigation = NavigationUiState.Explore) }
        }
    }

    /** Simple local filter: toggles distance ordering of the current search results. */
    fun toggleSortByDistance() {
        val searching = _uiState.value.navigation as? NavigationUiState.Searching ?: return
        _uiState.update { state ->
            state.copy(navigation = searching.copy(sortByDistance = !searching.sortByDistance))
        }
    }

    fun onQueryChange(text: String) {
        categorySearchJob?.cancel()
        val tooShort = text.trim().length < GeocodingRepository.MIN_QUERY_LENGTH
        _uiState.update { state ->
            val current = state.navigation as? NavigationUiState.Searching ?: NavigationUiState.Searching()
            val updated = if (tooShort) {
                current.copy(
                    query = text,
                    activeCategory = null,
                    isLoading = false,
                    suggestions = emptyList(),
                    noResults = false,
                    errorMessage = null,
                )
            } else {
                current.copy(
                    query = text,
                    activeCategory = null,
                    errorMessage = null,
                    noResults = false,
                )
            }
            state.copy(navigation = updated)
        }
        queryFlow.value = text
    }

    fun searchQuickCategory(category: QuickSearchCategory) {
        categorySearchJob?.cancel()
        queryFlow.value = ""
        _uiState.update {
            it.copy(
                navigation = NavigationUiState.Searching(
                    query = category.label,
                    activeCategory = category,
                    openKeyboard = false,
                    isLoading = true,
                ),
            )
        }
        categorySearchJob = viewModelScope.launch {
            try {
                val results = geocoder.searchCategory(category, near = currentPosition())
                _uiState.update { state ->
                    val searching = state.navigation as? NavigationUiState.Searching ?: return@update state
                    if (searching.activeCategory != category) return@update state
                    state.copy(
                        navigation = searching.copy(
                            isLoading = false,
                            suggestions = results,
                            noResults = results.isEmpty(),
                            errorMessage = null,
                        ),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _uiState.update { state ->
                    val searching = state.navigation as? NavigationUiState.Searching ?: return@update state
                    if (searching.activeCategory != category) return@update state
                    state.copy(
                        navigation = searching.copy(
                            isLoading = false,
                            suggestions = emptyList(),
                            errorMessage = "Ricerca non disponibile. Controlla la connessione.",
                        ),
                    )
                }
            }
        }
    }

    fun selectRecentDestination(recent: RecentDestination) {
        selectDestination(
            PlaceSuggestion(
                id = recent.id,
                title = recent.title,
                subtitle = recent.subtitle,
                location = recent.location,
                distanceMeters = currentPosition().distanceTo(recent.location),
            ),
        )
    }

    fun removeRecentDestination(id: String) {
        val updated = _uiState.value.recentDestinations.filterNot { it.id == id }
        _uiState.update { it.copy(recentDestinations = updated) }
        viewModelScope.launch {
            settingsRepository.update { it.copy(recentDestinations = updated) }
        }
    }

    private suspend fun runSearch(query: String) {
        if (query.length < GeocodingRepository.MIN_QUERY_LENGTH) {
            _uiState.update { state ->
                val searching = state.navigation as? NavigationUiState.Searching ?: return@update state
                state.copy(
                    navigation = searching.copy(
                        isLoading = false,
                        suggestions = emptyList(),
                        noResults = false,
                    ),
                )
            }
            return
        }
        _uiState.update { state ->
            val searching = state.navigation as? NavigationUiState.Searching ?: return@update state
            state.copy(navigation = searching.copy(isLoading = true, errorMessage = null))
        }
        try {
            val results = geocoder.search(query, near = currentPosition())
            _uiState.update { state ->
                val searching = state.navigation as? NavigationUiState.Searching ?: return@update state
                if (searching.query.trim() != query) return@update state
                state.copy(
                    navigation = searching.copy(
                        isLoading = false,
                        suggestions = results,
                        noResults = results.isEmpty(),
                    ),
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            _uiState.update { state ->
                val searching = state.navigation as? NavigationUiState.Searching ?: return@update state
                state.copy(
                    navigation = searching.copy(
                        isLoading = false,
                        suggestions = emptyList(),
                        errorMessage = "Ricerca non disponibile. Controlla la connessione.",
                    ),
                )
            }
        }
    }

    private fun saveRecentDestination(destination: PlaceSuggestion) {
        val item = RecentDestination(
            id = destination.id,
            title = destination.title,
            subtitle = destination.subtitle,
            location = destination.location,
        )
        val updated = (listOf(item) + _uiState.value.recentDestinations.filterNot {
            it.id == item.id || (it.title.equals(item.title, ignoreCase = true) && it.subtitle == item.subtitle)
        }).take(MAX_RECENTS)
        _uiState.update { it.copy(recentDestinations = updated) }
        viewModelScope.launch {
            settingsRepository.update { it.copy(recentDestinations = updated) }
        }
    }

    // endregion

    // region Routing & Turn-by-Turn guidance

    /** Long-press on the map in Explore: immediately plan a route and reverse-geocode the label. */
    fun onMapLongPress(location: GeoPoint) {
        if (_uiState.value.navigation !is NavigationUiState.Explore) return
        val coordsSubtitle = String.format(Locale.US, "%.5f, %.5f", location.lat, location.lon)
        val placeholder = PlaceSuggestion(
            id = "pin-${location.lat}-${location.lon}",
            title = "Posizione selezionata",
            subtitle = coordsSubtitle,
            location = location,
            distanceMeters = currentPosition().distanceTo(location),
        )
        selectDestination(placeholder, persistRecent = false)

        reverseGeocodeJob?.cancel()
        reverseGeocodeJob = viewModelScope.launch {
            val resolved = runCatching { geocoder.reverse(location) }.getOrNull() ?: return@launch
            val named = placeholder.copy(
                title = resolved.title.ifBlank { placeholder.title },
                subtitle = resolved.subtitle.ifBlank { placeholder.subtitle },
            )
            _uiState.update { state ->
                when (val nav = state.navigation) {
                    is NavigationUiState.RoutePreview -> if (nav.destination.id == placeholder.id) {
                        state.copy(
                            navigation = nav.copy(
                                destination = named,
                                route = nav.route?.copy(destinationName = named.title),
                            ),
                        )
                    } else {
                        state
                    }
                    is NavigationUiState.Navigating -> if (nav.destination.id == placeholder.id) {
                        state.copy(navigation = nav.copy(destination = named))
                    } else {
                        state
                    }
                    else -> state
                }
            }
        }
    }

    fun selectDestination(destination: PlaceSuggestion, persistRecent: Boolean = true) {
        val current = _uiState.value.navigation
        if (current is NavigationUiState.Searching && current.addStopMode) {
            addWaypoint(destination)
            return
        }
        clearPoiSelection()
        categorySearchJob?.cancel()
        rerouteJob?.cancel()
        rerouteJob = null
        navigationEngine = null
        queryFlow.value = ""
        previewSnapshot = null
        if (persistRecent) saveRecentDestination(destination)

        val start = currentVehiclePoint()
        if (start == null) {
            _uiState.update {
                it.copy(
                    navigation = NavigationUiState.RoutePreview(
                        destination = destination,
                        errorMessage = "Posizione del veicolo non ancora disponibile",
                    ),
                )
            }
            return
        }

        mockTracker()?.setPaused(true)
        val mode = _uiState.value.travelMode
        val preview = NavigationUiState.RoutePreview(
            destination = destination,
            isLoading = true,
            mode = mode,
        )
        _uiState.update {
            it.copy(
                navigation = preview,
                routeOverlay = RouteOverlay(
                    points = listOf(start, destination.location),
                    mode = RouteOverlayMode.PREVIEW,
                    origin = start,
                    destination = destination.location,
                    routeVersion = ++routeVersionCounter,
                ),
            )
        }
        requestRoutes(start, destination, emptyList(), mode)
    }

    /** Requests routes (with alternatives) for [mode] through [stops] in order, then shows the preview. */
    private fun requestRoutes(
        start: GeoPoint,
        destination: PlaceSuggestion,
        stops: List<PlaceSuggestion>,
        mode: TravelMode = _uiState.value.travelMode,
    ) {
        routingJob?.cancel()
        if (mode == TravelMode.TRANSIT && stops.isNotEmpty()) {
            setPreviewError(destination, TransitRouteProvider.NO_STOPS_MESSAGE, stops, mode)
            return
        }
        val loading = NavigationUiState.RoutePreview(
            destination = destination,
            stops = stops,
            mode = mode,
            isLoading = true,
        )
        previewSnapshot = loading
        _uiState.update { state -> state.copy(navigation = loading) }

        routingJob = viewModelScope.launch {
            try {
                val routes = computeRoutes(start, destination, stops, mode)
                val activeDest = (_uiState.value.navigation as? NavigationUiState.RoutePreview)
                    ?.destination ?: destination
                val namedRoutes = routes.map { it.copy(destinationName = activeDest.title) }
                val preview = NavigationUiState.RoutePreview(
                    destination = activeDest,
                    stops = stops,
                    route = namedRoutes.first(),
                    routeOptions = namedRoutes,
                    selectedRouteIndex = 0,
                    mode = mode,
                    isLoading = false,
                )
                previewSnapshot = preview
                val version = ++routeVersionCounter
                _uiState.update { state ->
                    state.copy(
                        navigation = preview,
                        routeOverlay = preview.toOverlay(version),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: RoutingException) {
                val state = _uiState.value
                val filtersActive = mode == TravelMode.CAR && (state.avoidTolls || state.avoidMotorways)
                val generic = when {
                    mode == TravelMode.TRANSIT -> TransitRouteProvider.NO_ROUTE_MESSAGE
                    filtersActive -> "Nessun percorso trovato con i filtri attivi. Prova a disattivarli."
                    else -> "Nessun percorso trovato"
                }
                val message = error.message?.takeIf { it.isNotBlank() && it != "Nessun percorso trovato" }
                    ?: generic
                setPreviewError(destination, message, stops, mode)
            } catch (_: IOException) {
                setPreviewError(destination, "Percorso non disponibile. Controlla la connessione.", stops, mode)
            } catch (_: Exception) {
                setPreviewError(destination, "Risposta del servizio percorsi non valida", stops, mode)
            }
        }
    }

    private fun providerFor(mode: TravelMode): RouteProvider =
        if (mode == TravelMode.TRANSIT) transitProvider else routeProvider

    /** Car routes with active toll/motorway filters go through Valhalla; all others use OSRM. */
    private suspend fun computeRoutes(
        start: GeoPoint,
        destination: PlaceSuggestion,
        stops: List<PlaceSuggestion>,
        mode: TravelMode,
    ): List<RouteResult> {
        val state = _uiState.value
        if (mode == TravelMode.CAR && (state.avoidTolls || state.avoidMotorways)) {
            return valhallaProvider.routes(
                start = start,
                destination = destination.location,
                destinationName = destination.title,
                waypoints = stops.map { it.location },
                avoidTolls = state.avoidTolls,
                avoidMotorways = state.avoidMotorways,
            )
        }
        return providerFor(mode).routes(
            start = start,
            destination = destination.location,
            destinationName = destination.title,
            waypoints = stops.map { it.location },
            mode = mode,
        )
    }

    private fun NavigationUiState.RoutePreview.toOverlay(version: Int): RouteOverlay? {
        val selected = route ?: return null
        if (selected.coordinates.size < 2) return null
        return RouteOverlay(
            points = selected.coordinates,
            mode = RouteOverlayMode.PREVIEW,
            origin = selected.coordinates.first(),
            destination = destination.location,
            routeVersion = version,
            alternatives = routeOptions
                .filterIndexed { index, _ -> index != selectedRouteIndex }
                .map { it.coordinates }
                .filter { it.size >= 2 },
        )
    }

    /** Selects one of the previewed alternative routes without a new network request. */
    fun selectRouteOption(index: Int) {
        val preview = _uiState.value.navigation as? NavigationUiState.RoutePreview ?: return
        if (preview.isLoading) return
        val selected = preview.routeOptions.getOrNull(index) ?: return
        val updated = preview.copy(
            route = selected,
            selectedRouteIndex = index,
            errorMessage = null,
        )
        previewSnapshot = updated
        val version = ++routeVersionCounter
        _uiState.update { state ->
            state.copy(navigation = updated, routeOverlay = updated.toOverlay(version))
        }
    }

    /** "+ Tappa" in RoutePreview: opens search to pick an intermediate stop. */
    fun openWaypointSearch() {
        val preview = _uiState.value.navigation as? NavigationUiState.RoutePreview ?: return
        if (preview.isLoading || preview.mode == TravelMode.TRANSIT) return
        previewSnapshot = preview
        categorySearchJob?.cancel()
        queryFlow.value = ""
        _uiState.update {
            it.copy(
                navigation = NavigationUiState.Searching(addStopMode = true, openKeyboard = true),
                selectedPoi = null,
                poiDetails = null,
            )
        }
    }

    /** Adds [stop] to the current preview (from add-stop search) and recomputes the route. */
    private fun addWaypoint(stop: PlaceSuggestion) {
        categorySearchJob?.cancel()
        queryFlow.value = ""
        val snapshot = previewSnapshot
        if (snapshot == null) {
            closeSearch()
            return
        }
        val duplicate = stop.id == snapshot.destination.id || snapshot.stops.any { it.id == stop.id }
        val stops = if (duplicate) snapshot.stops else snapshot.stops + stop
        val start = currentVehiclePoint() ?: snapshot.route?.coordinates?.first()
        if (start == null) {
            _uiState.update { it.copy(navigation = snapshot) }
            return
        }
        requestRoutes(start, snapshot.destination, stops, snapshot.mode)
    }

    /** Removes an intermediate stop from the preview and recomputes the route. */
    fun removeStop(index: Int) {
        val preview = _uiState.value.navigation as? NavigationUiState.RoutePreview ?: return
        if (preview.isLoading || index !in preview.stops.indices) return
        val start = currentVehiclePoint() ?: preview.route?.coordinates?.first() ?: return
        requestRoutes(start, preview.destination, preview.stops.filterIndexed { i, _ -> i != index }, preview.mode)
    }

    private fun setPreviewError(
        destination: PlaceSuggestion,
        message: String,
        stops: List<PlaceSuggestion> = emptyList(),
        mode: TravelMode = _uiState.value.travelMode,
    ) {
        val current = _uiState.value.navigation as? NavigationUiState.RoutePreview
        val activeDest = current?.destination ?: destination
        val activeStops = current?.stops ?: stops
        val preview = NavigationUiState.RoutePreview(
            destination = activeDest,
            stops = activeStops,
            route = null,
            isLoading = false,
            errorMessage = message,
            mode = mode,
        )
        previewSnapshot = preview
        _uiState.update { state -> state.copy(navigation = preview) }
    }

    fun retryRouting() {
        val preview = _uiState.value.navigation as? NavigationUiState.RoutePreview ?: return
        val start = currentVehiclePoint() ?: preview.route?.coordinates?.first()
        if (start == null) {
            setPreviewError(preview.destination, "Posizione del veicolo non ancora disponibile", preview.stops, preview.mode)
            return
        }
        requestRoutes(start, preview.destination, preview.stops, preview.mode)
    }

    /** "AVVIA": enters Turn-by-Turn guidance along the previewed OSRM route. */
    fun startNavigation() {
        val preview = _uiState.value.navigation as? NavigationUiState.RoutePreview ?: return
        val route = preview.route ?: return
        rerouteJob?.cancel()
        rerouteJob = null
        previewSnapshot = null

        val engine = NavigationEngine(route)
        navigationEngine = engine
        voiceGuidance.resetForNewRoute()

        mockTracker()?.let { tracker ->
            tracker.setRoute(
                MockRoute.fromPath(
                    points = route.coordinates,
                    distanceMeters = route.totalDistanceMeters,
                    durationSeconds = route.totalDurationSeconds,
                ),
            )
            tracker.setPaused(false)
            simulationOnSearchedRoute = true
        }

        val initialStep = initialManeuverStep(route)
        val followingStep = route.steps.getOrNull(initialStep.index + 1)
        val initialLanes = initialStep.lanes.ifEmpty {
            route.steps.getOrNull(initialStep.index - 1)?.lanes.orEmpty()
        }.takeIf { it.size >= 2 }.orEmpty()
        val version = ++routeVersionCounter

        _uiState.update { state ->
            state.copy(
                navigation = NavigationUiState.Navigating(
                    destination = preview.destination,
                    route = route,
                    currentStep = initialStep,
                    nextStep = followingStep,
                    showNextHint = followingStep != null && initialStep.distanceMeters < NEXT_HINT_THRESHOLD_METERS,
                    lanes = initialLanes,
                    distanceToNextManeuverMeters = route.steps.firstOrNull()?.distanceMeters
                        ?: route.totalDistanceMeters,
                    remainingDistanceMeters = route.totalDistanceMeters,
                    remainingDurationSeconds = route.totalDurationSeconds,
                    stops = preview.stops,
                ),
                routeOverlay = RouteOverlay(
                    points = route.coordinates,
                    mode = RouteOverlayMode.ACTIVE,
                    passedTail = emptyList(),
                    origin = route.coordinates.first(),
                    destination = preview.destination.location,
                    routeVersion = version,
                ),
            )
        }
        mapController.setNavigationLock(true)
        mapController.recenter()
    }

    /** "ANNULLA" / "X" / "FINE": stops guidance, silences TTS and returns to Explore. */
    fun exitNavigation() {
        endNavigation(resumeLoop = true)
        mapController.recenter()
    }

    private fun endNavigation(resumeLoop: Boolean) {
        routingJob?.cancel()
        routingJob = null
        reverseGeocodeJob?.cancel()
        reverseGeocodeJob = null
        rerouteJob?.cancel()
        rerouteJob = null
        poiDetailsJob?.cancel()
        poiDetailsJob = null
        previewSnapshot = null
        navigationEngine = null
        voiceGuidance.stop()
        mapController.setNavigationLock(false)

        mockTracker()?.let { tracker ->
            if (resumeLoop && simulationOnSearchedRoute) {
                val start = currentVehiclePoint()?.let {
                    RouteGeometry(mockRoute.points, closed = true).project(it.lat, it.lon).alongMeters
                } ?: 0.0
                tracker.setRoute(mockRoute, start)
            }
            tracker.setPaused(false)
        }
        simulationOnSearchedRoute = false

        _uiState.update { state ->
            state.copy(
                navigation = NavigationUiState.Explore,
                routeOverlay = if (state.isMockMode) loopOverlay else null,
                selectedPoi = null,
                poiDetails = null,
            )
        }
    }

    private fun triggerReroute(
        start: GeoPoint,
        destination: PlaceSuggestion,
        stops: List<PlaceSuggestion> = emptyList(),
    ) {
        rerouteJob?.cancel()
        val remainingStops = stops.filter { start.distanceTo(it.location) > STOP_PASSED_METERS }
        voiceGuidance.announceReroute()
        _uiState.update { state ->
            val nav = state.navigation as? NavigationUiState.Navigating ?: return@update state
            if (nav.destination.id != destination.id) return@update state
            state.copy(navigation = nav.copy(isRerouting = true))
        }
        lateinit var job: Job
        job = viewModelScope.launch {
            try {
                val mode = _uiState.value.travelMode
                val newRoute = computeRoutes(start, destination, remainingStops, mode).first()
                val nav = _uiState.value.navigation as? NavigationUiState.Navigating ?: return@launch
                if (nav.destination.id != destination.id) return@launch
                val engine = navigationEngine ?: return@launch

                val now = SystemClock.elapsedRealtime()
                engine.replaceRoute(newRoute, now)
                voiceGuidance.resetForNewRoute()

                if (simulationOnSearchedRoute) {
                    mockTracker()?.setRoute(
                        MockRoute.fromPath(
                            points = newRoute.coordinates,
                            distanceMeters = newRoute.totalDistanceMeters,
                            durationSeconds = newRoute.totalDurationSeconds,
                        ),
                    )
                }

                val version = ++routeVersionCounter
                val latestFix = _uiState.value.vehicle
                if (latestFix != null) {
                    val update = engine.onLocationUpdate(latestFix, now)
                    applyNavigationUpdate(
                        nav.copy(route = newRoute, isRerouting = false, stops = remainingStops),
                        update,
                        version,
                    )
                } else {
                    val step = initialManeuverStep(newRoute)
                    _uiState.update { state ->
                        state.copy(
                            navigation = nav.copy(
                                route = newRoute,
                                stops = remainingStops,
                                currentStep = step,
                                distanceToNextManeuverMeters = newRoute.totalDistanceMeters,
                                remainingDistanceMeters = newRoute.totalDistanceMeters,
                                remainingDurationSeconds = newRoute.totalDurationSeconds,
                                isRerouting = false,
                            ),
                            routeOverlay = RouteOverlay(
                                points = newRoute.coordinates,
                                mode = RouteOverlayMode.ACTIVE,
                                destination = destination.location,
                                routeVersion = version,
                            ),
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                navigationEngine?.onRerouteFailed(SystemClock.elapsedRealtime())
                _uiState.update { state ->
                    val nav = state.navigation as? NavigationUiState.Navigating ?: return@update state
                    if (!nav.isRerouting) return@update state
                    state.copy(navigation = nav.copy(isRerouting = false))
                }
            } finally {
                if (rerouteJob === job) rerouteJob = null
            }
        }
        rerouteJob = job
    }

    // endregion

    private fun onFix(fix: VehicleState) {
        val stats = tripTracker.onFix(fix)
        mapController.onLocation(fix)

        val engine = navigationEngine
        val nav = _uiState.value.navigation as? NavigationUiState.Navigating
        if (engine == null || nav == null) {
            _uiState.update { it.copy(vehicle = fix, stats = stats) }
            return
        }

        val now = SystemClock.elapsedRealtime()
        val update = engine.onLocationUpdate(fix, now)
        voiceGuidance.onNavigationUpdate(update, fix.speedKmh)

        if (update.backOnRoute && rerouteJob?.isActive == true) {
            rerouteJob?.cancel()
            rerouteJob = null
        }

        if (update.arrived) {
            rerouteJob?.cancel()
            rerouteJob = null
            navigationEngine = null
            _uiState.update { state ->
                state.copy(
                    vehicle = fix,
                    stats = stats,
                    navigation = NavigationUiState.Arrived(destination = nav.destination),
                    routeOverlay = null,
                )
            }
            return
        }

        _uiState.update { it.copy(vehicle = fix, stats = stats) }
        applyNavigationUpdate(
            nav = nav.copy(isRerouting = if (update.backOnRoute) false else nav.isRerouting),
            update = update,
            routeVersion = _uiState.value.routeOverlay?.routeVersion ?: routeVersionCounter,
        )

        if (update.rerouteRequired) {
            triggerReroute(GeoPoint(fix.lat, fix.lon), nav.destination, nav.stops)
        }
    }

    private fun applyNavigationUpdate(
        nav: NavigationUiState.Navigating,
        update: com.vicemaps.vicenav.navigation.NavigationUpdate,
        routeVersion: Int,
    ) {
        val showNext = update.nextStep != null &&
            (update.distanceBetweenCurrentAndNextStepMeters ?: Double.MAX_VALUE) < NEXT_HINT_THRESHOLD_METERS
        _uiState.update { state ->
            state.copy(
                navigation = nav.copy(
                    currentStep = update.currentStep,
                    nextStep = update.nextStep,
                    showNextHint = showNext,
                    lanes = update.lanes,
                    distanceToNextManeuverMeters = update.distanceToNextManeuverMeters,
                    remainingDistanceMeters = update.remainingDistanceMeters,
                    remainingDurationSeconds = update.remainingDurationSeconds,
                ),
                routeOverlay = RouteOverlay(
                    points = update.remainingRouteCoordinates,
                    passedTail = update.passedTailCoordinates,
                    mode = RouteOverlayMode.ACTIVE,
                    destination = nav.destination.location,
                    routeVersion = routeVersion,
                ),
            )
        }
    }

    private fun initialManeuverStep(route: RouteResult): RouteStep {
        val steps = route.steps
        if (steps.isEmpty()) {
            return RouteStep(
                index = 0,
                distanceMeters = route.totalDistanceMeters,
                durationSeconds = route.totalDurationSeconds,
                roadName = route.destinationName,
                roadRef = "",
                maneuverType = "arrive",
                maneuverModifier = null,
                maneuverLocation = route.coordinates.last(),
                roundaboutExit = null,
                lanes = emptyList(),
                geometryStartIndex = route.coordinates.lastIndex,
            )
        }
        return if (steps.size > 1 && steps.first().maneuverType == "depart") steps[1] else steps.first()
    }

    private fun currentVehiclePoint(): GeoPoint? =
        _uiState.value.vehicle?.let { GeoPoint(it.lat, it.lon) }

    private fun currentPosition(): GeoPoint =
        currentVehiclePoint() ?: mapController.camera.value.let { GeoPoint(it.lat, it.lon) }

    private fun mockTracker(): MockDriveTracker? = activeTracker.value as? MockDriveTracker

    private fun refreshTracking() {
        if (!initialized) return

        val mockMode = _uiState.value.isMockMode
        val canRun = mockMode || _uiState.value.hasLocationPermission
        if (!canRun) {
            if (activeTracker.value != null) {
                activeTracker.value?.stop()
                activeTracker.value = null
                resetSession()
            }
            syncDeviceHeading()
            return
        }

        val current = activeTracker.value
        val desired: LocationTracker = if (mockMode) {
            if (current is MockDriveTracker) current else MockDriveTracker(mockRoute)
        } else if (current is GpsLocationTracker) {
            current
        } else {
            gpsTracker ?: GpsLocationTracker(getApplication()).also { gpsTracker = it }
        }

        if (current !== desired) {
            current?.stop()
            simulationOnSearchedRoute = false
            resetSession()
            activeTracker.value = desired
        }

        if (hostStarted || isNavigating()) {
            desired.start()
        } else {
            desired.stop()
        }
        syncDeviceHeading()
    }

    /** The puck follows the phone compass only with real GPS; the simulator uses travel bearing. */
    private fun syncDeviceHeading() {
        val heading = if (activeTracker.value is GpsLocationTracker) {
            deviceHeadingTracker.headingDeg.value
        } else {
            null
        }
        mapController.setDeviceHeading(heading)
    }

    /** Mirrors active guidance into the foreground service notification and home widget. */
    private fun publishNavigationStatus(state: DriveUiState) {
        val nav = state.navigation as? NavigationUiState.Navigating
        if (nav == null) {
            NavigationStatusBus.active.value = null
            if (navigationServiceStarted) {
                navigationServiceStarted = false
                NavigationService.stop(getApplication())
            }
            return
        }
        NavigationStatusBus.active.value = ActiveNavigation(
            destinationTitle = nav.destination.title,
            instruction = ItalianManeuverFormatter.formatBannerInstruction(nav.currentStep),
            distanceText = ItalianManeuverFormatter.formatBannerDistance(nav.distanceToNextManeuverMeters),
            remainingDistanceMeters = nav.remainingDistanceMeters,
            remainingDurationSeconds = nav.remainingDurationSeconds,
        )
        if (!navigationServiceStarted) {
            navigationServiceStarted = true
            runCatching { ContextCompat.startForegroundService(getApplication(), android.content.Intent(getApplication(), NavigationService::class.java)) }
        }
    }

    private fun resetSession() {
        rerouteJob?.cancel()
        rerouteJob = null
        navigationEngine = null
        voiceGuidance.stop()
        tripTracker.reset()
        mapController.reset()
        previewSnapshot = null
        _uiState.update {
            it.copy(vehicle = null, stats = TripStats(), selectedPoi = null, poiDetails = null)
        }
    }

    private fun applyThemeMode(mode: ThemeMode) {
        val theme = resolveTheme(mode)
        _uiState.update {
            it.copy(themeMode = mode, theme = if (theme?.config?.id == it.theme?.config?.id) it.theme else theme)
        }
    }

    private fun resolveTheme(mode: ThemeMode): LoadedTheme? =
        themes[ThemeRepository.themeIdFor(mode)] ?: themes.values.firstOrNull()

    private suspend fun loadThemes(): Map<String, LoadedTheme> = withContext(Dispatchers.IO) {
        listOf(ThemeRepository.DAY_THEME_ID, ThemeRepository.NIGHT_THEME_ID)
            .mapNotNull { id -> runCatching { themeRepository.loadTheme(id) }.getOrNull()?.let { id to it } }
            .toMap()
    }

    private companion object {
        const val AUTO_THEME_CHECK_MILLIS = 60_000L
        const val SEARCH_DEBOUNCE_MILLIS = 350L
        const val NEXT_HINT_THRESHOLD_METERS = 250.0
        const val MAX_RECENTS = 5
        const val STOP_PASSED_METERS = 80.0
    }
}
