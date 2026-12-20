package com.vicemaps.vicenav.ui.drive

import android.app.Application
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vicemaps.vicenav.config.MapLayerMode
import com.vicemaps.vicenav.config.RecentDestination
import com.vicemaps.vicenav.config.SavedPlace
import com.vicemaps.vicenav.config.SavedPlaceKind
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
import com.vicemaps.vicenav.map.CameraPose
import com.vicemaps.vicenav.map.CameraSwitchAnimator
import com.vicemaps.vicenav.map.CameraSwitchPlan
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
import com.vicemaps.vicenav.offline.OfflineMapServer
import com.vicemaps.vicenav.offline.OfflineRegionStore
import com.vicemaps.vicenav.routing.OsrmRouteProvider
import com.vicemaps.vicenav.routing.RouteProvider
import com.vicemaps.vicenav.routing.RoutingException
import com.vicemaps.vicenav.routing.SpeedLimitRepository
import com.vicemaps.vicenav.routing.TransitRouteProvider
import com.vicemaps.vicenav.routing.TravelMode
import com.vicemaps.vicenav.routing.ValhallaRouteProvider
import com.vicemaps.vicenav.routing.model.RouteResult
import com.vicemaps.vicenav.routing.model.RouteStep
import com.vicemaps.vicenav.routing.model.SpeedLimitSegment
import com.vicemaps.vicenav.search.GeocodingRepository
import com.vicemaps.vicenav.search.NearbyCategories
import com.vicemaps.vicenav.search.NearbyPlaceCategory
import com.vicemaps.vicenav.search.OsmDetailsRepository
import com.vicemaps.vicenav.search.PlaceSuggestion
import com.vicemaps.vicenav.search.PoiEnrichmentRepository
import com.vicemaps.vicenav.search.PoiDetails
import com.vicemaps.vicenav.search.QuickSearchCategory
import com.vicemaps.vicenav.search.PoiNameMatcher
import com.vicemaps.vicenav.search.TilePoiSource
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Owns the drive session: active [LocationTracker] (GPS or simulation), trip stats, destination
 * search + recents, OSRM routing, Turn-by-Turn [NavigationEngine], [VoiceGuidanceManager] and
 * [MapController]. Completely decoupled from Compose / MapView for future Android Auto reuse.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class DriveViewModel(application: Application) : AndroidViewModel(application) {
    private val settingsRepository = SettingsRepository(application)
    private val themeRepository = ThemeRepository(application)
    private val tilePoiSource = TilePoiSource(fetchTile = { z, x, y -> readMapTile(z, x, y) })
    private val geocoder = GeocodingRepository(tilePois = tilePoiSource)
    private var prefetchJob: Job? = null
    private var lastPrefetchTile: Long? = null
    private var instantSearchJob: Job? = null

    /** Last query whose complete (final) results were published; instant results never replace them. */
    @Volatile private var lastFinalQuery: String? = null

    /** Remote tile path template (`/planet/<version>/{z}/{x}/{y}.pbf`), resolved once per session. */
    @Volatile private var mapTilePathTemplate: String? = null
    private val osmDetails = OsmDetailsRepository()
    private val poiEnrichment = PoiEnrichmentRepository()
    private val routeProvider: RouteProvider = OsrmRouteProvider()
    private val transitProvider: RouteProvider = TransitRouteProvider()
    private val valhallaProvider = ValhallaRouteProvider()
    private val speedLimitRepository = SpeedLimitRepository()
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

    /** Place card shown before "Indicazioni": back/annulla on the route preview reopens it. */
    private var previewReturnPoi: Pair<PoiSelection, PoiDetails?>? = null
    private var offlineJob: Job? = null
    private var speedLimitJob: Job? = null
    private var activeSpeedLimits: List<SpeedLimitSegment> = emptyList()
    private var navigationEngine: NavigationEngine? = null
    private var rerouteAnnouncedForEpisode = false
    private var lastPublishedStatusKey: PublishedStatusKey? = null
    private var routeVersionCounter = 0
    private var cameraSwitchSeq = 0
    /** True after picking a new destination so the next loaded route plays the search flight. */
    private var pendingCameraFlight = false
    /** Snapshot of the RoutePreview kept while the user picks an intermediate stop. */
    private var previewSnapshot: NavigationUiState.RoutePreview? = null
    /** Snapshot of Navigating kept while the user searches a stop along the route. */
    private var navigatingSnapshot: NavigationUiState.Navigating? = null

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
                    cameraSwitchAnimation = settings.cameraSwitchAnimation,
                    recentDestinations = settings.recentDestinations,
                    savedPlaces = settings.savedPlaces,
                    mapLayerMode = settings.mapLayerMode,
                    isMockMode = settings.mockMode,
                    settingsLoaded = true,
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
            NavigationStatusBus.stopRequests.collect { exitNavigation() }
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

        // Preload the map places around the user whenever they enter a new tile, so searching is instant.
        viewModelScope.launch {
            _uiState
                .map { state -> state.vehicle?.let { tilePoiSource.tileKeyFor(GeoPoint(it.lat, it.lon)) } }
                .distinctUntilChanged()
                .collect { key -> if (key != null) prefetchAround(currentPosition()) }
        }

        viewModelScope.launch {
            queryFlow
                .debounce {
                    if (geocoder.isUsingBackup) BACKUP_SEARCH_DEBOUNCE_MILLIS else SEARCH_DEBOUNCE_MILLIS
                }
                .collectLatest { query ->
                    val searching = _uiState.value.navigation as? NavigationUiState.Searching ?: return@collectLatest
                    if (searching.activeCategory != null || searching.showResultsOnMap) return@collectLatest
                    val trimmed = query.trim()
                    if (trimmed != searching.query.trim()) return@collectLatest
                    runSearch(trimmed)
                }
        }
    }

    override fun onCleared() {
        super.onCleared()
        NavigationStatusBus.active.value = null
        NavigationService.stop(getApplication())
        offlineJob?.cancel()
        speedLimitJob?.cancel()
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

    private fun isNavigating(): Boolean =
        _uiState.value.navigation is NavigationUiState.Navigating || navigatingSnapshot != null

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

    /** Persisted toggle "ANIMAZIONE CAMERA": cinematic search flight ON / standard overview OFF. */
    fun setCameraSwitchAnimation(enabled: Boolean) {
        if (_uiState.value.cameraSwitchAnimation == enabled) return
        _uiState.update { it.copy(cameraSwitchAnimation = enabled) }
        viewModelScope.launch {
            settingsRepository.update { it.copy(cameraSwitchAnimation = enabled) }
        }
    }

    // region POI selection

    fun onPoiSelected(poi: PoiSelection) {
        val state = _uiState.value
        if (!state.poiIconsEnabled || state.navigation !is NavigationUiState.Explore) return
        focusPoi(poi)
    }

    /** Shows [poi]'s info card and glides the map onto it, loading photos, info and reviews. */
    private fun focusPoi(poi: PoiSelection, returnToExplore: Boolean = true) {
        poiDetailsJob?.cancel()
        _uiState.update {
            it.copy(
                navigation = if (returnToExplore) NavigationUiState.Explore else it.navigation,
                selectedPoi = poi,
                poiFocusSeq = it.poiFocusSeq + 1,
                poiDetails = null,
            )
        }
        poiDetailsJob = viewModelScope.launch {
            val details: PoiDetails = coroutineScope {
                val osmDeferred = async {
                    try {
                        osmDetails.detailsFor(poi.location, poi.name, poi.osmRef)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                }
                val enrichmentDeferred = async {
                    try {
                        poiEnrichment.enrich(poi.location, poi.name)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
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
        val canNavigate = state.navigation is NavigationUiState.Explore ||
            (state.navigation is NavigationUiState.Searching && state.navigation.showResultsOnMap)
        if (!canNavigate) return
        val returnTo = poi to state.poiDetails
        selectDestination(
            PlaceSuggestion(
                id = poi.osmRef ?: "poi-${poi.location.lat}-${poi.location.lon}",
                title = poi.name,
                subtitle = poi.categoryLabel,
                location = poi.location,
                distanceMeters = currentPosition().distanceTo(poi.location),
            ),
        )
        previewReturnPoi = returnTo
    }

    /** Back from the route preview: reopens the place card the route was planned from. */
    private fun reopenPreviewSourcePoi(): Boolean {
        val (poi, details) = previewReturnPoi ?: return false
        previewReturnPoi = null
        if (_uiState.value.navigation !is NavigationUiState.RoutePreview) return false
        endNavigation(resumeLoop = true)
        _uiState.update {
            it.copy(selectedPoi = poi, poiDetails = details, poiFocusSeq = it.poiFocusSeq + 1)
        }
        if (details == null) focusPoi(poi)
        return true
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

    /** "PANORAMICA" in RoutePreview: toggles between destination landing view and route bounds. */
    fun togglePreviewOverview() {
        val preview = _uiState.value.navigation as? NavigationUiState.RoutePreview ?: return
        if (preview.isLoading || preview.route == null) return
        val overview = !preview.isOverviewMode
        val updated = preview.copy(isOverviewMode = overview)
        previewSnapshot = updated
        _uiState.update { it.copy(navigation = updated) }
        val plan = if (overview) {
            CameraSwitchAnimator.buildOverviewPlan(currentCameraPose())
        } else {
            CameraSwitchAnimator.buildEaseToDestinationPlan(currentCameraPose(), preview.destination.location)
        }
        emitCameraSwitch(plan)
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

    fun setMapLayerMode(mode: MapLayerMode) {
        if (_uiState.value.mapLayerMode == mode) return
        _uiState.update { it.copy(mapLayerMode = mode) }
        viewModelScope.launch {
            settingsRepository.update { it.copy(mapLayerMode = mode) }
        }
    }

    // region Saved places

    fun toggleSavePoi(poi: PoiSelection) {
        val existing = _uiState.value.savedPlaces.firstOrNull { saved ->
            saved.kind == SavedPlaceKind.FAVORITE && (
                (poi.osmRef != null && saved.id == poi.osmRef) ||
                    saved.location.distanceTo(poi.location) <= SAVED_MATCH_METERS
                )
        }
        val updated = if (existing != null) {
            _uiState.value.savedPlaces.filterNot { it.id == existing.id }
        } else {
            val place = SavedPlace(
                id = poi.osmRef ?: "fav-${poi.location.lat}-${poi.location.lon}",
                title = poi.name,
                subtitle = poi.categoryLabel,
                location = poi.location,
                kind = SavedPlaceKind.FAVORITE,
                iconId = poi.iconId,
            )
            listOf(place) + _uiState.value.savedPlaces
        }
        _uiState.update { it.copy(savedPlaces = updated) }
        viewModelScope.launch {
            settingsRepository.update { it.copy(savedPlaces = updated) }
        }
    }

    fun openSavedPlacePicker(kind: SavedPlaceKind) {
        categorySearchJob?.cancel()
        queryFlow.value = ""
        previewSnapshot = null
        navigatingSnapshot = null
        _uiState.update {
            it.copy(
                navigation = NavigationUiState.Searching(
                    savedPlacePickerKind = kind,
                    openKeyboard = true,
                ),
                selectedPoi = null,
                poiDetails = null,
            )
        }
    }

    fun selectSavedPlace(place: SavedPlace) {
        if (place.kind == SavedPlaceKind.HOME || place.kind == SavedPlaceKind.WORK) {
            selectDestination(
                PlaceSuggestion(
                    id = place.id,
                    title = place.title,
                    subtitle = place.subtitle,
                    location = place.location,
                    distanceMeters = currentPosition().distanceTo(place.location),
                ),
            )
        } else {
            focusPoi(
                PoiSelection(
                    name = place.title,
                    categoryLabel = place.subtitle.ifBlank { "Luogo salvato" },
                    iconId = place.iconId,
                    location = place.location,
                    osmRef = place.id.takeIf { OSM_REF_PATTERN.matches(it) },
                ),
            )
        }
    }

    fun removeSavedPlace(id: String) {
        val updated = _uiState.value.savedPlaces.filterNot { it.id == id }
        _uiState.update { it.copy(savedPlaces = updated) }
        viewModelScope.launch {
            settingsRepository.update { it.copy(savedPlaces = updated) }
        }
    }

    // endregion

    // region Search & recents

    fun openSearch(openKeyboard: Boolean = true) {
        categorySearchJob?.cancel()
        prefetchAround(searchAnchor())
        queryFlow.value = ""
        previewSnapshot = null
        navigatingSnapshot = null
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
        val navSnap = navigatingSnapshot
        val snapshot = previewSnapshot
        when {
            searching?.addStopDuringNavigation == true && navSnap != null -> {
                navigatingSnapshot = null
                _uiState.update { it.copy(navigation = navSnap, selectedPoi = null, poiDetails = null) }
                mapController.recenter()
            }
            searching?.addStopMode == true && snapshot != null -> {
                _uiState.update { it.copy(navigation = snapshot, selectedPoi = null, poiDetails = null) }
            }
            else -> {
                navigatingSnapshot = null
                _uiState.update {
                    it.copy(navigation = NavigationUiState.Explore, selectedPoi = null, poiDetails = null)
                }
            }
        }
    }

    /** Switches the active search between tappable map pins and the scrollable results list. */
    fun setSearchResultsOnMap(onMap: Boolean) {
        val searching = _uiState.value.navigation as? NavigationUiState.Searching ?: return
        _uiState.update { state ->
            state.copy(
                navigation = searching.copy(showResultsOnMap = onMap, openKeyboard = false),
                selectedPoi = null,
                poiDetails = null,
                searchResultsFrameSeq = if (onMap && searching.suggestions.isNotEmpty()) {
                    state.searchResultsFrameSeq + 1
                } else {
                    state.searchResultsFrameSeq
                },
            )
        }
    }

    /** Handles IME Search action: shows multiple results as pins on the map like Google Maps. */
    fun submitSearch() {
        val searching = _uiState.value.navigation as? NavigationUiState.Searching ?: return
        if (searching.savedPlacePickerKind != null) {
            searching.suggestions.firstOrNull()?.let(::selectSearchSuggestion)
            return
        }
        if (searching.suggestions.size == 1) {
            selectSearchSuggestion(searching.suggestions.first())
            return
        }
        if (searching.suggestions.isNotEmpty()) {
            setSearchResultsOnMap(true)
            return
        }
        val query = searching.query.trim()
        if (query.length >= GeocodingRepository.MIN_QUERY_LENGTH) {
            _uiState.update { state ->
                val cur = state.navigation as? NavigationUiState.Searching ?: return@update state
                state.copy(
                    navigation = cur.copy(showResultsOnMap = true, openKeyboard = false),
                    selectedPoi = null,
                    poiDetails = null,
                )
            }
            if (!searching.isLoading) {
                categorySearchJob?.cancel()
                categorySearchJob = viewModelScope.launch { runSearch(query) }
            }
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
                    showResultsOnMap = false,
                    isLoading = false,
                    suggestions = emptyList(),
                    noResults = false,
                    errorMessage = null,
                    categorySuggestions = NearbyCategories.suggestionsFor(text),
                )
            } else {
                current.copy(
                    query = text,
                    activeCategory = null,
                    showResultsOnMap = false,
                    errorMessage = null,
                    noResults = false,
                    categorySuggestions = NearbyCategories.suggestionsFor(text),
                )
            }
            state.copy(navigation = updated)
        }
        queryFlow.value = text
        showInstantResults(text.trim())
    }

    /**
     * Results while typing, with no debounce: places already loaded in memory are matched in a few
     * milliseconds and shown at once; the complete search (online geocoder, more tiles) follows.
     */
    private fun showInstantResults(query: String) {
        instantSearchJob?.cancel()
        if (query.length < GeocodingRepository.MIN_QUERY_LENGTH) return
        val anchor = searchAnchor()
        instantSearchJob = viewModelScope.launch(Dispatchers.Default) {
            val hits = tilePoiSource.instantSearch(query, anchor, GeocodingRepository.NEARBY_LIMIT)
            if (hits.isNotEmpty() && lastFinalQuery != query) {
                publishSearchResults(query, withUserDistance(hits), final = false)
            }
        }
    }

    /** Loads the map places around [point] ahead of a search (once per tile). */
    private fun prefetchAround(point: GeoPoint) {
        val key = tilePoiSource.tileKeyFor(point)
        if (key == lastPrefetchTile && prefetchJob?.isActive == true) return
        lastPrefetchTile = key
        prefetchJob = viewModelScope.launch { tilePoiSource.prefetch(point) }
    }

    fun searchQuickCategory(category: QuickSearchCategory, anchorOverride: GeoPoint? = null) {
        categorySearchJob?.cancel()
        queryFlow.value = ""
        val currentSearching = _uiState.value.navigation as? NavigationUiState.Searching
        val alongRoute = currentSearching?.addStopDuringNavigation == true && navigatingSnapshot != null
        val navSnap = navigatingSnapshot
        _uiState.update {
            it.copy(
                navigation = NavigationUiState.Searching(
                    query = category.label,
                    activeCategory = category,
                    openKeyboard = false,
                    isLoading = true,
                    addStopMode = alongRoute || currentSearching?.addStopMode == true,
                    addStopDuringNavigation = alongRoute,
                    showResultsOnMap = true,
                ),
            )
        }
        categorySearchJob = viewModelScope.launch {
            try {
                val anchor = when {
                    anchorOverride != null -> anchorOverride
                    alongRoute && navSnap != null -> routeLookaheadPoint(navSnap.route, currentPosition())
                    else -> searchAnchor()
                }
                _uiState.update { state ->
                    val searching = state.navigation as? NavigationUiState.Searching ?: return@update state
                    if (searching.activeCategory != category) return@update state
                    state.copy(navigation = searching.copy(searchAnchor = anchor))
                }
                val raw = withUserDistance(geocoder.searchCategory(category, near = anchor))
                val results = if (alongRoute && navSnap != null && navSnap.route.coordinates.size >= 2) {
                    val geom = RouteGeometry(navSnap.route.coordinates, closed = false)
                    raw.sortedBy { geom.project(it.location.lat, it.location.lon).offsetMeters }
                } else {
                    raw
                }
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
                        searchResultsFrameSeq = if (results.isNotEmpty()) {
                            state.searchResultsFrameSeq + 1
                        } else {
                            state.searchResultsFrameSeq
                        },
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

    private suspend fun runSearch(query: String, anchorOverride: GeoPoint? = null) {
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
        val near = anchorOverride ?: searchAnchor()
        _uiState.update { state ->
            val searching = state.navigation as? NavigationUiState.Searching ?: return@update state
            state.copy(navigation = searching.copy(isLoading = true, errorMessage = null, searchAnchor = near))
        }
        try {
            val match = NearbyCategories.match(query)
            val results = if (match != null && match.exact) {
                searchCategoryPlaces(match.categories, near) { partial ->
                    publishSearchResults(query, partial, final = false)
                }
            } else {
                coroutineScope {
                    // Local map places first (instant, typo tolerant), then the online geocoder.
                    val names = async { geocoder.searchPlaceNames(query, near) }
                    val remote = async {
                        try {
                            Result.success(geocoder.search(query, near = near))
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            Result.failure(error)
                        }
                    }
                    val category = match?.let { async { searchCategoryPlaces(it.categories, near) {} } }
                    val nameHits = names.await()
                    if (nameHits.isNotEmpty()) {
                        publishSearchResults(query, withUserDistance(nameHits.map { it.suggestion }), final = false)
                    }
                    val remoteResult = remote.await()
                    val categoryHits = category?.await()
                    val remoteHits = remoteResult.getOrNull().orEmpty()
                    if (remoteResult.isFailure && nameHits.isEmpty() && categoryHits.isNullOrEmpty()) {
                        throw remoteResult.exceptionOrNull()!!
                    }
                    mergeTextSearchResults(query, nameHits, remoteHits, categoryHits)
                }
            }
            publishSearchResults(query, withUserDistance(results), final = true)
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

    /** Every nearby place of [categories] (read from the map tiles, Nominatim as backup). */
    private suspend fun searchCategoryPlaces(
        categories: List<NearbyPlaceCategory>,
        near: GeoPoint,
        onPartial: suspend (List<PlaceSuggestion>) -> Unit,
    ): List<PlaceSuggestion> {
        if (categories.size > 1) {
            return geocoder.searchNearbyCategories(categories, near, GeocodingRepository.NEARBY_LIMIT) { partial ->
                onPartial(withUserDistance(partial))
            }
        }
        val category = categories.first()
        return geocoder.searchNearby(
            query = category.searchQuery,
            osmTag = category.osmTag,
            near = near,
            limit = GeocodingRepository.NEARBY_LIMIT,
            useTagQuery = category.useTagQuery,
            onPartial = { partial -> onPartial(withUserDistance(partial)) },
            category = category,
        )
    }

    /**
     * Where to search: the vehicle, or the area shown on the map when the user has moved it away
     * (like Google Maps searching the visible area).
     */
    private fun searchAnchor(): GeoPoint {
        val camera = mapController.camera.value.let { GeoPoint(it.lat, it.lon) }
        val vehicle = currentVehiclePoint() ?: return camera
        val movedAway = !mapController.isFollowing.value &&
            vehicle.distanceTo(camera) > SEARCH_AREA_SHIFT_METERS
        return if (movedAway) camera else vehicle
    }

    /** Distances in the list are always from the user, even when searching another area. */
    private fun withUserDistance(results: List<PlaceSuggestion>): List<PlaceSuggestion> {
        val vehicle = currentVehiclePoint() ?: return results
        return results.map { it.copy(distanceMeters = vehicle.distanceTo(it.location)) }
    }

    /** Repeats the current search around the area shown on the map ("Cerca in questa zona"). */
    fun searchThisArea() {
        val searching = _uiState.value.navigation as? NavigationUiState.Searching ?: return
        val center = mapController.camera.value.let { GeoPoint(it.lat, it.lon) }
        val query = searching.query.trim()
        categorySearchJob?.cancel()
        val quick = searching.activeCategory
        if (quick != null) {
            searchQuickCategory(quick, anchorOverride = center)
            return
        }
        if (query.length < GeocodingRepository.MIN_QUERY_LENGTH) return
        _uiState.update { state ->
            val cur = state.navigation as? NavigationUiState.Searching ?: return@update state
            state.copy(
                navigation = cur.copy(suggestions = emptyList(), searchAnchor = center),
                selectedPoi = null,
                poiDetails = null,
            )
        }
        categorySearchJob = viewModelScope.launch { runSearch(query, anchorOverride = center) }
    }

    /** Tapping a "search nearby" keyword row: searches that category and shows the pins. */
    fun selectCategorySuggestion(label: String) {
        categorySearchJob?.cancel()
        _uiState.update { state ->
            val cur = state.navigation as? NavigationUiState.Searching ?: return@update state
            state.copy(
                navigation = cur.copy(
                    query = label,
                    categorySuggestions = emptyList(),
                    showResultsOnMap = true,
                    openKeyboard = false,
                    suggestions = emptyList(),
                    noResults = false,
                    errorMessage = null,
                ),
            )
        }
        queryFlow.value = label
        categorySearchJob = viewModelScope.launch { runSearch(label.trim()) }
    }

    /** Publishes search suggestions only while [query] is still the text in the search bar. */
    private fun publishSearchResults(query: String, results: List<PlaceSuggestion>, final: Boolean) {
        _uiState.update { state ->
            val searching = state.navigation as? NavigationUiState.Searching ?: return@update state
            if (searching.query.trim() != query) return@update state
            if (final) lastFinalQuery = query
            // Frame the pins once when they first appear and once more with the final list, not on
            // every partial batch, so the map does not jump while results stream in.
            val reframe = searching.showResultsOnMap && results.isNotEmpty() && results != searching.suggestions &&
                (searching.suggestions.isEmpty() || final)
            state.copy(
                navigation = searching.copy(
                    isLoading = !final,
                    suggestions = results,
                    noResults = final && results.isEmpty(),
                    errorMessage = null,
                ),
                searchResultsFrameSeq = if (reframe) state.searchResultsFrameSeq + 1 else state.searchResultsFrameSeq,
            )
        }
    }

    /** Reads a map vector tile through the map's own disk cache (works offline once cached). */
    private suspend fun readMapTile(z: Int, x: Int, y: Int): ByteArray? = withContext(Dispatchers.IO) {
        val app = getApplication<Application>()
        val template = mapTilePathTemplate
            ?: OfflineMapServer.tilePathTemplate(app)?.also { mapTilePathTemplate = it }
            ?: return@withContext null
        val path = template.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")
        if (!OfflineMapServer.downloadToCache(app, path)) return@withContext null
        val file = File(OfflineMapServer.cacheDir(app), OfflineMapServer.cacheRelativePath(path))
        if (file.exists() && file.length() > 0L) file.readBytes() else null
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

    /** Long-press on the map in Explore: drop a pin, show its info card and reverse-geocode it. */
    fun onMapLongPress(location: GeoPoint) {
        if (_uiState.value.navigation !is NavigationUiState.Explore) return
        val coordsSubtitle = String.format(Locale.US, "%.5f, %.5f", location.lat, location.lon)
        val placeholder = PoiSelection(
            name = "Posizione selezionata",
            categoryLabel = coordsSubtitle,
            iconId = DEFAULT_POI_ICON_ID,
            location = location,
        )
        focusPoi(placeholder)

        reverseGeocodeJob?.cancel()
        reverseGeocodeJob = viewModelScope.launch {
            val resolved = try {
                geocoder.reverse(location)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } ?: return@launch
            val named = placeholder.copy(
                name = resolved.title.ifBlank { placeholder.name },
                categoryLabel = resolved.subtitle.ifBlank { placeholder.categoryLabel },
                osmRef = resolved.id.takeIf { OSM_REF_PATTERN.matches(it) },
            )
            val replaced = _uiState.value.selectedPoi?.location == location &&
                _uiState.value.selectedPoi?.name == placeholder.name
            if (replaced) {
                _uiState.update { it.copy(selectedPoi = named) }
                if (previewReturnPoi?.first?.location == location) {
                    previewReturnPoi = named to previewReturnPoi?.second
                }
            }
        }
    }

    /**
     * Picks a suggestion from the search dropdown (typed text, category chip or voice result):
     * closes the search, moves the map onto the place and shows its info card. The route is
     * computed only after tapping "Indicazioni" on the card.
     */
    fun selectSearchSuggestion(suggestion: PlaceSuggestion) {
        val searching = _uiState.value.navigation as? NavigationUiState.Searching
        val pickerKind = searching?.savedPlacePickerKind
        if (pickerKind != null) {
            categorySearchJob?.cancel()
            queryFlow.value = ""
            val place = SavedPlace(
                id = suggestion.id,
                title = suggestion.title,
                subtitle = suggestion.subtitle,
                location = suggestion.location,
                kind = pickerKind,
                iconId = if (pickerKind == SavedPlaceKind.HOME) "poi_place" else "poi_bank",
            )
            val updated = listOf(place) + _uiState.value.savedPlaces.filterNot { it.kind == pickerKind }
            _uiState.update {
                it.copy(savedPlaces = updated, navigation = NavigationUiState.Explore)
            }
            viewModelScope.launch {
                settingsRepository.update { it.copy(savedPlaces = updated) }
            }
            return
        }
        if (searching?.addStopMode == true) {
            addWaypoint(suggestion)
            return
        }
        categorySearchJob?.cancel()
        val keepMapPins = searching != null && searching.suggestions.size > 1
        if (!keepMapPins) {
            queryFlow.value = ""
        }
        if (keepMapPins) {
            _uiState.update { state ->
                val cur = state.navigation as? NavigationUiState.Searching ?: return@update state
                state.copy(navigation = cur.copy(showResultsOnMap = true, openKeyboard = false))
            }
        }
        focusPoi(
            PoiSelection(
                name = suggestion.title,
                categoryLabel = suggestion.subtitle.ifBlank { "Luogo" },
                iconId = suggestion.iconId ?: searching?.let(::searchIconFor) ?: DEFAULT_POI_ICON_ID,
                location = suggestion.location,
                osmRef = suggestion.id.takeIf { OSM_REF_PATTERN.matches(it) },
            ),
            returnToExplore = !keepMapPins,
        )
    }

    private fun searchIconFor(searching: NavigationUiState.Searching): String =
        searching.activeCategory?.iconId
            ?: NearbyCategories.forQuery(searching.query)?.iconId
            ?: DEFAULT_POI_ICON_ID

    fun selectDestination(destination: PlaceSuggestion, persistRecent: Boolean = true) {
        val current = _uiState.value.navigation
        if (current is NavigationUiState.Searching && current.addStopMode) {
            addWaypoint(destination)
            return
        }
        clearPoiSelection()
        previewReturnPoi = null
        categorySearchJob?.cancel()
        rerouteJob?.cancel()
        rerouteJob = null
        navigationEngine = null
        queryFlow.value = ""
        previewSnapshot = null
        pendingCameraFlight = true
        cancelCameraSwitch()
        if (persistRecent) saveRecentDestination(destination)

        val start = currentVehiclePoint()
        if (start == null) {
            pendingCameraFlight = false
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
        val preserveOverview = (_uiState.value.navigation as? NavigationUiState.RoutePreview)
            ?.isOverviewMode == true && !pendingCameraFlight
        val loading = NavigationUiState.RoutePreview(
            destination = destination,
            stops = stops,
            mode = mode,
            isLoading = true,
            isOverviewMode = preserveOverview,
        )
        previewSnapshot = loading
        _uiState.update { state -> state.copy(navigation = loading) }

        routingJob = viewModelScope.launch {
            try {
                val routes = computeRoutes(start, destination, stops, mode)
                val activeDest = (_uiState.value.navigation as? NavigationUiState.RoutePreview)
                    ?.destination ?: destination
                val namedRoutes = routes.map { it.copy(destinationName = activeDest.title) }
                val isNewSearch = pendingCameraFlight
                pendingCameraFlight = false
                // With the animation OFF a new search shows the standard route overview framing.
                val overview = (!isNewSearch && preserveOverview) ||
                    (isNewSearch && !_uiState.value.cameraSwitchAnimation)
                val preview = NavigationUiState.RoutePreview(
                    destination = activeDest,
                    stops = stops,
                    route = namedRoutes.first(),
                    routeOptions = namedRoutes,
                    selectedRouteIndex = 0,
                    mode = mode,
                    isLoading = false,
                    isOverviewMode = overview,
                )
                previewSnapshot = preview
                val version = ++routeVersionCounter
                _uiState.update { state ->
                    state.copy(
                        navigation = preview,
                        routeOverlay = preview.toOverlay(version),
                    )
                }
                if (isNewSearch) {
                    val state = _uiState.value
                    val plan = CameraSwitchAnimator.buildSearchPlan(
                        vehicle = state.vehicle,
                        fallbackCenter = start,
                        currentCamera = currentCameraPose(),
                        destination = activeDest.location,
                        enabled = state.cameraSwitchAnimation,
                    )
                    emitCameraSwitch(plan)
                } else if (overview) {
                    emitCameraSwitch(CameraSwitchAnimator.buildOverviewPlan(currentCameraPose()))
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
        startBearingDeg: Double? = null,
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
                startBearingDeg = startBearingDeg,
            )
        }
        return providerFor(mode).routes(
            start = start,
            destination = destination.location,
            destinationName = destination.title,
            waypoints = stops.map { it.location },
            mode = mode,
            startBearingDeg = startBearingDeg,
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
                .mapIndexedNotNull { index, option ->
                    if (index == selectedRouteIndex || option.coordinates.size < 2) {
                        null
                    } else {
                        AlternativeRouteOverlay(routeIndex = index, points = option.coordinates)
                    }
                },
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
        navigatingSnapshot = null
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

    /** Opens search to add a stop / POI along the active route without ending guidance. */
    fun openNavigationStopSearch() {
        val nav = _uiState.value.navigation as? NavigationUiState.Navigating ?: return
        if (_uiState.value.travelMode == TravelMode.TRANSIT) return
        navigatingSnapshot = nav
        previewSnapshot = null
        categorySearchJob?.cancel()
        queryFlow.value = ""
        _uiState.update {
            it.copy(
                navigation = NavigationUiState.Searching(
                    addStopMode = true,
                    addStopDuringNavigation = true,
                    openKeyboard = true,
                ),
            )
        }
    }

    /** Adds [stop] to the current preview or active route and recomputes. */
    private fun addWaypoint(stop: PlaceSuggestion) {
        categorySearchJob?.cancel()
        queryFlow.value = ""
        val navSnap = navigatingSnapshot
        if (navSnap != null) {
            navigatingSnapshot = null
            val passedCount = navigationEngine?.passedWaypointCount ?: 0
            val updatedStops = mergeNavigationStops(
                existingStops = navSnap.stops,
                passedWaypointCount = passedCount,
                newStop = stop,
                destinationId = navSnap.destination.id,
            )
            val start = currentVehiclePoint() ?: navSnap.route.coordinates.first()
            _uiState.update {
                it.copy(
                    navigation = navSnap.copy(stops = updatedStops, isRerouting = true),
                    selectedPoi = null,
                    poiDetails = null,
                )
            }
            triggerReroute(start, navSnap.destination, updatedStops, dropPassedWaypoints = false)
            mapController.recenter()
            return
        }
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

    private fun routeLookaheadPoint(route: RouteResult, fallback: GeoPoint): GeoPoint {
        val coords = route.coordinates
        if (coords.size < 2) return fallback
        var accumulated = 0.0
        for (i in 1 until coords.size) {
            accumulated += coords[i - 1].distanceTo(coords[i])
            if (accumulated >= ALONG_ROUTE_LOOKAHEAD_METERS) return coords[i]
        }
        return coords[coords.size / 2]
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
            isOverviewMode = current?.isOverviewMode == true,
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
        previewReturnPoi = null

        val engine = NavigationEngine(route)
        navigationEngine = engine
        rerouteAnnouncedForEpisode = false
        voiceGuidance.resetForNewRoute()
        fetchSpeedLimitsFor(route)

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
        val initialLanes = initialStep.lanes.takeIf { it.size >= 2 }.orEmpty()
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
        val state = _uiState.value
        val vehicle = state.vehicle
        val startPoint = vehicle?.let { GeoPoint(it.lat, it.lon) } ?: route.coordinates.first()
        val distanceMeters = startPoint.distanceTo(preview.destination.location)
        if (state.cameraSwitchAnimation && vehicle != null &&
            distanceMeters >= CameraSwitchAnimator.FAR_THRESHOLD_METERS
        ) {
            // Compact return animation: MapPanel recenters on the vehicle when it completes.
            val plan =             CameraSwitchAnimator.buildReturnPlan(
                currentCamera = currentCameraPose(),
                vehicle = vehicle,
                drivingCamera = mapController.followPoseFor(vehicle),
                distanceMeters = distanceMeters,
            )
            emitCameraSwitch(plan)
        } else if (vehicle != null) {
            // Animation OFF (or short distance): cut straight to the 3D driving view.
            val driving = mapController.followPoseFor(vehicle)
            mapController.syncCamera(
                lat = vehicle.lat,
                lon = vehicle.lon,
                zoom = driving.zoom,
                bearingDeg = driving.bearingDeg,
                pitchDeg = driving.pitchDeg,
            )
            mapController.recenter()
        } else {
            mapController.recenter()
        }
    }

    /** "ANNULLA" / "X" / "FINE": stops guidance, silences TTS and returns to Explore. */
    fun exitNavigation() {
        if (reopenPreviewSourcePoi()) return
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
        navigatingSnapshot = null
        pendingCameraFlight = false
        cancelCameraSwitch()
        speedLimitJob?.cancel()
        speedLimitJob = null
        activeSpeedLimits = emptyList()
        navigationEngine = null
        rerouteAnnouncedForEpisode = false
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
                speedLimitKmh = null,
            )
        }
    }

    private fun triggerReroute(
        start: GeoPoint,
        destination: PlaceSuggestion,
        stops: List<PlaceSuggestion> = emptyList(),
        dropPassedWaypoints: Boolean = true,
    ) {
        rerouteJob?.cancel()
        val remainingStops = if (dropPassedWaypoints) {
            val passedCount = navigationEngine?.passedWaypointCount ?: 0
            stops.drop(passedCount).filterIndexed { index, stop ->
                index > 0 || start.distanceTo(stop.location) > STOP_PASSED_METERS
            }
        } else {
            stops
        }
        if (!rerouteAnnouncedForEpisode) {
            rerouteAnnouncedForEpisode = true
            voiceGuidance.announceReroute()
        }
        val heading = _uiState.value.vehicle
            ?.takeIf { it.speedKmh >= MIN_REROUTE_BEARING_SPEED_KMH }
            ?.bearing?.toDouble()
        _uiState.update { state ->
            val nav = state.navigation as? NavigationUiState.Navigating ?: return@update state
            if (nav.destination.id != destination.id) return@update state
            state.copy(navigation = nav.copy(isRerouting = true))
        }
        lateinit var job: Job
        job = viewModelScope.launch {
            try {
                val mode = _uiState.value.travelMode
                val newRoute = computeRoutes(start, destination, remainingStops, mode, heading).first()
                val nav = _uiState.value.navigation as? NavigationUiState.Navigating ?: return@launch
                if (nav.destination.id != destination.id) return@launch
                val engine = navigationEngine ?: return@launch

                val now = SystemClock.elapsedRealtime()
                engine.replaceRoute(newRoute, now)
                rerouteAnnouncedForEpisode = false
                voiceGuidance.resetForNewRoute()
                fetchSpeedLimitsFor(newRoute)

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
        val liveNav = (_uiState.value.navigation as? NavigationUiState.Navigating) ?: navigatingSnapshot
        if (engine == null || liveNav == null) {
            _uiState.update { it.copy(vehicle = fix, stats = stats) }
            return
        }
        val showingNav = _uiState.value.navigation is NavigationUiState.Navigating

        val now = SystemClock.elapsedRealtime()
        val update = engine.onLocationUpdate(fix, now)
        voiceGuidance.onNavigationUpdate(update, fix.speedKmh)

        if (update.backOnRoute) {
            rerouteAnnouncedForEpisode = false
            if (rerouteJob?.isActive == true) {
                rerouteJob?.cancel()
                rerouteJob = null
            }
        }

        if (update.arrived) {
            rerouteJob?.cancel()
            rerouteJob = null
            speedLimitJob?.cancel()
            speedLimitJob = null
            activeSpeedLimits = emptyList()
            navigationEngine = null
            navigatingSnapshot = null
            rerouteAnnouncedForEpisode = false
            val sideHint = ItalianManeuverFormatter.formatArrivalSide(update.currentStep.maneuverModifier)
            _uiState.update { state ->
                state.copy(
                    vehicle = fix,
                    stats = stats,
                    navigation = NavigationUiState.Arrived(
                        destination = liveNav.destination,
                        arrivalSideHint = sideHint,
                    ),
                    routeOverlay = null,
                    speedLimitKmh = null,
                    selectedPoi = null,
                    poiDetails = null,
                )
            }
            if (!hostStarted) refreshTracking()
            return
        }

        val currentLimit = SpeedLimitRepository.limitAt(activeSpeedLimits, update.alongMeters)
        val routeVersion = _uiState.value.routeOverlay?.routeVersion ?: routeVersionCounter
        val showNext = update.nextStep != null &&
            (update.distanceBetweenCurrentAndNextStepMeters ?: Double.MAX_VALUE) < NEXT_HINT_THRESHOLD_METERS
        val updatedNav = liveNav.copy(
            currentStep = update.currentStep,
            nextStep = update.nextStep,
            showNextHint = showNext,
            lanes = update.lanes,
            distanceToNextManeuverMeters = update.distanceToNextManeuverMeters,
            remainingDistanceMeters = update.remainingDistanceMeters,
            remainingDurationSeconds = update.remainingDurationSeconds,
            isRerouting = if (update.backOnRoute) false else liveNav.isRerouting,
        )
        val updatedOverlay = RouteOverlay(
            points = update.remainingRouteCoordinates,
            passedTail = update.passedTailCoordinates,
            mode = RouteOverlayMode.ACTIVE,
            destination = liveNav.destination.location,
            routeVersion = routeVersion,
        )
        if (showingNav) {
            _uiState.update { state ->
                state.copy(
                    vehicle = fix,
                    stats = stats,
                    speedLimitKmh = currentLimit,
                    navigation = updatedNav,
                    routeOverlay = updatedOverlay,
                )
            }
            if (update.rerouteRequired) {
                triggerReroute(GeoPoint(fix.lat, fix.lon), liveNav.destination, liveNav.stops)
            }
        } else {
            // Keep guidance, route overlay and notification alive while searching for a stop.
            navigatingSnapshot = updatedNav
            _uiState.update { state ->
                state.copy(
                    vehicle = fix,
                    stats = stats,
                    speedLimitKmh = currentLimit,
                    routeOverlay = updatedOverlay,
                )
            }
            publishNavigationStatus(_uiState.value)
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

    private fun currentCameraPose(): CameraPose = mapController.camera.value.let {
        CameraPose(it.lat, it.lon, it.zoom, it.pitchDeg, it.bearingDeg)
    }

    private fun emitCameraSwitch(plan: CameraSwitchPlan) {
        val request = CameraSwitchRequest(++cameraSwitchSeq, plan)
        _uiState.update { it.copy(cameraSwitch = request) }
    }

    private fun cancelCameraSwitch() {
        if (_uiState.value.cameraSwitch != null) {
            _uiState.update { it.copy(cameraSwitch = null) }
        }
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

    private data class PublishedStatusKey(
        val destinationTitle: String,
        val instruction: String,
        val distanceText: String,
        val remainingDistanceBucket: Int,
        val remainingMinutes: Int,
    )

    /** Mirrors active guidance into the foreground service notification and home widget. */
    private fun publishNavigationStatus(state: DriveUiState) {
        val nav = (state.navigation as? NavigationUiState.Navigating) ?: navigatingSnapshot
        if (nav == null) {
            lastPublishedStatusKey = null
            NavigationStatusBus.active.value = null
            if (navigationServiceStarted) {
                navigationServiceStarted = false
                NavigationService.stop(getApplication())
            }
            return
        }
        val instruction = ItalianManeuverFormatter.formatBannerInstruction(nav.currentStep)
        val distanceText = ItalianManeuverFormatter.formatBannerDistance(nav.distanceToNextManeuverMeters)
        val key = PublishedStatusKey(
            destinationTitle = nav.destination.title,
            instruction = instruction,
            distanceText = distanceText,
            remainingDistanceBucket = (nav.remainingDistanceMeters / 50.0).roundToInt(),
            remainingMinutes = (nav.remainingDurationSeconds / 60.0).roundToInt(),
        )
        if (key != lastPublishedStatusKey) {
            lastPublishedStatusKey = key
            NavigationStatusBus.active.value = ActiveNavigation(
                destinationTitle = nav.destination.title,
                instruction = instruction,
                distanceText = distanceText,
                remainingDistanceMeters = nav.remainingDistanceMeters,
                remainingDurationSeconds = nav.remainingDurationSeconds,
            )
        }
        if (!navigationServiceStarted) {
            if (NavigationService.hasLocationPermission(getApplication())) {
                navigationServiceStarted = true
                NavigationService.start(getApplication())
            }
        }
    }

    private fun fetchSpeedLimitsFor(route: RouteResult) {
        speedLimitJob?.cancel()
        speedLimitJob = null
        activeSpeedLimits = emptyList()
        _uiState.update { it.copy(speedLimitKmh = null) }
        if (_uiState.value.travelMode != TravelMode.CAR) return
        speedLimitJob = viewModelScope.launch {
            val segments = try {
                speedLimitRepository.fetchForRoute(route.coordinates)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            if (navigationEngine?.activeRoute === route) {
                activeSpeedLimits = segments
            }
        }
    }

    private fun resetSession() {
        rerouteJob?.cancel()
        rerouteJob = null
        speedLimitJob?.cancel()
        speedLimitJob = null
        activeSpeedLimits = emptyList()
        navigationEngine = null
        rerouteAnnouncedForEpisode = false
        voiceGuidance.stop()
        tripTracker.reset()
        mapController.reset()
        previewSnapshot = null
        navigatingSnapshot = null
        pendingCameraFlight = false
        cancelCameraSwitch()
        _uiState.update {
            it.copy(
                vehicle = null,
                stats = TripStats(),
                selectedPoi = null,
                poiDetails = null,
                speedLimitKmh = null,
            )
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

    internal companion object {
        /**
         * Orders a free-text search like Google Maps: places whose name strongly matches the text
         * (from the map or the geocoder) come first, best match first; then, for a misspelt keyword
         * like "ristornte", the nearby category places; then weaker matches. When the text is a
         * place name that only resembles a keyword ("Trento" ~ "treno"), the place wins.
         */
        internal fun mergeTextSearchResults(
            query: String,
            nameHits: List<TilePoiSource.ScoredSuggestion>,
            remote: List<PlaceSuggestion>,
            categoryHits: List<PlaceSuggestion>?,
        ): List<PlaceSuggestion> {
            val scoredRemote = remote.mapIndexed { index, place ->
                // Keep the geocoder's own ranking among equally scored results.
                TilePoiSource.ScoredSuggestion(place, PoiNameMatcher.score(query, place.title) - index * 0.001)
            }
            // Exact names keep the geocoder's importance order (a city before a bar with its name);
            // other strong matches lose a little per km so the closest similar place wins.
            val strong = (nameHits + scoredRemote)
                .filter { it.score >= STRONG_NAME_SCORE }
                .sortedByDescending { hit ->
                    if (hit.score >= EXACT_NAME_SCORE) {
                        2.0 + hit.score
                    } else {
                        hit.score - ((hit.suggestion.distanceMeters ?: 0.0) / 1_000.0).coerceAtMost(30.0) * 0.01
                    }
                }
                .map { it.suggestion }
            val weakNames = nameHits.filter { it.score < STRONG_NAME_SCORE }.map { it.suggestion }
            val weakRemote = scoredRemote.filter { it.score < STRONG_NAME_SCORE }.map { it.suggestion }
            val ordered = if (!categoryHits.isNullOrEmpty() && strong.isEmpty()) {
                categoryHits + weakNames + weakRemote
            } else {
                strong + weakRemote + weakNames + categoryHits.orEmpty()
            }
            val seenIds = HashSet<String>()
            val kept = ArrayList<PlaceSuggestion>()
            for (place in ordered) {
                if (!seenIds.add(place.id)) continue
                val duplicate = kept.any {
                    it.title.equals(place.title, ignoreCase = true) &&
                        it.location.distanceTo(place.location) < DUPLICATE_PLACE_METERS
                }
                if (!duplicate) kept.add(place)
            }
            return kept.take(GeocodingRepository.NEARBY_LIMIT)
        }

        private const val STRONG_NAME_SCORE = 0.9
        private const val EXACT_NAME_SCORE = 0.99
        private const val DUPLICATE_PLACE_METERS = 80.0

        private const val AUTO_THEME_CHECK_MILLIS = 60_000L
        private const val SEARCH_DEBOUNCE_MILLIS = 250L

        /** Searches the area shown on the map once it is this far from the vehicle. */
        private const val SEARCH_AREA_SHIFT_METERS = 2_000.0

        /** Longer pause while searches go to Nominatim, which does not allow live autocomplete. */
        private const val BACKUP_SEARCH_DEBOUNCE_MILLIS = 900L

        /** Photon/Nominatim place ids that point at an OSM element (`N123`, `W45`, `R6`). */
        private val OSM_REF_PATTERN = Regex("[NWR]\\d+")
        private const val NEXT_HINT_THRESHOLD_METERS = 250.0
        private const val MAX_RECENTS = 5
        private const val STOP_PASSED_METERS = 80.0
        private const val MIN_REROUTE_BEARING_SPEED_KMH = 5f
        private const val SAVED_MATCH_METERS = 25.0
        private const val ALONG_ROUTE_LOOKAHEAD_METERS = 2_000.0
        private const val DEFAULT_POI_ICON_ID = "poi_place"

        /**
         * Drops already-passed intermediate stops and prepends [newStop] unless it duplicates
         * the destination or an active stop still ahead.
         */
        internal fun mergeNavigationStops(
            existingStops: List<PlaceSuggestion>,
            passedWaypointCount: Int,
            newStop: PlaceSuggestion,
            destinationId: String,
        ): List<PlaceSuggestion> {
            val activeStops = existingStops.drop(passedWaypointCount.coerceAtLeast(0))
            val duplicate = newStop.id == destinationId || activeStops.any { it.id == newStop.id }
            return if (duplicate) activeStops else listOf(newStop) + activeStops
        }
    }
}
