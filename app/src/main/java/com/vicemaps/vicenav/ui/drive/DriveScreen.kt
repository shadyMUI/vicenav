package com.vicemaps.vicenav.ui.drive

import com.vicemaps.vicenav.i18n.L10n
import android.Manifest
import android.app.Activity
import android.content.Context
import com.vicemaps.vicenav.ui.components.ResumeTripCard
import com.vicemaps.vicenav.ui.components.RenamePlaceDialog
import com.vicemaps.vicenav.ui.components.NoticeBanner
import com.vicemaps.vicenav.trips.TripRecord
import com.vicemaps.vicenav.offline.OfflineRegion
import android.view.Gravity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vicemaps.vicenav.config.MapLayerMode
import com.vicemaps.vicenav.config.RecentDestination
import com.vicemaps.vicenav.config.SavedPlace
import com.vicemaps.vicenav.config.SavedPlaceKind
import com.vicemaps.vicenav.config.ThemeMode
import com.vicemaps.vicenav.config.VoiceGuidanceMode
import com.vicemaps.vicenav.config.findFavorite
import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.core.model.HudPalette
import com.vicemaps.vicenav.map.MapController
import com.vicemaps.vicenav.map.PoiSelection
import com.vicemaps.vicenav.routing.TravelMode
import com.vicemaps.vicenav.search.PlaceSuggestion
import com.vicemaps.vicenav.search.QuickSearchCategory
import com.vicemaps.vicenav.themes.ThemeRepository
import com.vicemaps.vicenav.ui.components.ActiveSearchBar
import com.vicemaps.vicenav.ui.components.ArrivedCard
import com.vicemaps.vicenav.ui.components.BackAction
import com.vicemaps.vicenav.ui.components.ExploreSearchBar
import com.vicemaps.vicenav.i18n.AppLanguage
import com.vicemaps.vicenav.ui.components.HudLabel
import com.vicemaps.vicenav.ui.components.FasterRouteCard
import com.vicemaps.vicenav.ui.components.HudToggleChip
import com.vicemaps.vicenav.ui.components.NavigationEtaBarMinHeight
import com.vicemaps.vicenav.ui.components.OfflineRouteTag
import com.vicemaps.vicenav.ui.components.ParkingSuggestionChip
import com.vicemaps.vicenav.ui.components.PermissionSettingsCard
import com.vicemaps.vicenav.ui.components.SpeedCameraBadge
import com.vicemaps.vicenav.ui.components.TripHistoryScreen
import com.vicemaps.vicenav.ui.components.HudStyle
import com.vicemaps.vicenav.ui.components.MapBackButton
import com.vicemaps.vicenav.ui.components.MapLayersButton
import com.vicemaps.vicenav.ui.components.MapLayersPanel
import com.vicemaps.vicenav.ui.components.NavigationEtaBar
import com.vicemaps.vicenav.ui.components.NavigationRightActions
import com.vicemaps.vicenav.ui.components.NorthBadge
import com.vicemaps.vicenav.ui.components.PermissionCard
import com.vicemaps.vicenav.ui.components.PoiCard
import com.vicemaps.vicenav.ui.components.QuickCategoryRow
import com.vicemaps.vicenav.ui.components.QuickSettingsPanel
import com.vicemaps.vicenav.ui.components.RecenterButton
import com.vicemaps.vicenav.ui.components.RoutePreviewCard
import com.vicemaps.vicenav.ui.components.SearchResultsDropdown
import com.vicemaps.vicenav.ui.components.Speedometer
import com.vicemaps.vicenav.ui.components.TripStatsLine
import com.vicemaps.vicenav.ui.components.TurnByTurnBanner
import com.vicemaps.vicenav.ui.components.backActionFor
import com.vicemaps.vicenav.ui.components.formatArrivalClock
import com.vicemaps.vicenav.ui.components.formatDistance
import com.vicemaps.vicenav.ui.components.formatTravelTime
import com.vicemaps.vicenav.ui.components.searchAreaThresholdMeters
import com.vicemaps.vicenav.ui.components.speechLanguageTag
import com.vicemaps.vicenav.ui.offline.OfflineMapsScreen
import com.vicemaps.vicenav.ui.theme.LocalVicePalette
import com.vicemaps.vicenav.ui.theme.ViceNavTheme
import java.util.Locale
import kotlin.math.abs

/**
 * Stateful entry point: permission handling, host lifecycle hooks and theme selection.
 */
@Composable
fun DriveRoute(viewModel: DriveViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val hostView = LocalView.current

    // Keep the screen on ONLY while turn-by-turn navigation is active (including in-nav stop search).
    val keepScreenOn = state.navigation is NavigationUiState.Navigating ||
        (state.navigation as? NavigationUiState.Searching)?.addStopDuringNavigation == true
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { }
    LaunchedEffect(keepScreenOn) {
        hostView.keepScreenOn = keepScreenOn
        if (keepScreenOn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Location turned off in system settings: ask to turn it on with the system dialog.
    val locationSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) viewModel.recenterCamera()
    }
    val promptEnableLocation: () -> Unit = {
        requestLocationServices(
            context = context,
            onResolution = { request -> runCatching { locationSettingsLauncher.launch(request) } },
        )
    }

    var hasPermission by remember { mutableStateOf(hasLocationPermission(context)) }
    var hasPrecise by remember { mutableStateOf(hasPreciseLocationPermission(context)) }
    var pendingGpsSwitch by rememberSaveable { mutableStateOf(false) }
    var pendingPreciseStart by rememberSaveable { mutableStateOf(false) }
    var permissionPrompt by rememberSaveable { mutableStateOf<PermissionPrompt?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            hasLocationPermission(context)
        hasPermission = granted
        hasPrecise = hasPreciseLocationPermission(context)
        if (pendingGpsSwitch && granted) {
            viewModel.setMockMode(false)
        }
        pendingGpsSwitch = false
        if (pendingPreciseStart) {
            pendingPreciseStart = false
            if (hasPrecise) viewModel.startNavigation() else permissionPrompt = PermissionPrompt.PRECISE_LOCATION
        }
        if (granted) {
            promptEnableLocation()
        } else if (!canAskLocationAgain(context)) {
            // The system may not show its dialog any more: offer the app settings instead.
            permissionPrompt = PermissionPrompt.LOCATION
        }
    }

    // Once per app launch, in GPS mode: if location is off, ask to turn it on.
    var startupLocationChecked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.settingsLoaded) {
        if (!state.settingsLoaded || startupLocationChecked) return@LaunchedEffect
        startupLocationChecked = true
        if (!state.isMockMode && hasLocationPermission(context)) promptEnableLocation()
    }

    // Recenter button: in GPS mode first make sure location can actually be read.
    val recenterWithLocationCheck: () -> Unit = {
        if (!state.isMockMode) {
            if (!hasLocationPermission(context)) {
                permissionLauncher.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                )
            } else {
                promptEnableLocation()
            }
        }
        viewModel.recenterCamera()
    }

    // Approximate positions are off by kilometres: guidance with the GPS needs the precise ones.
    val startNavigationWithPreciseLocation: () -> Unit = {
        if (!state.isMockMode && hasLocationPermission(context) && !hasPreciseLocationPermission(context)) {
            pendingPreciseStart = true
            permissionLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            )
        } else {
            viewModel.startNavigation()
        }
    }

    LaunchedEffect(hasPermission, hasPrecise) {
        viewModel.setLocationPermission(hasPermission, hasPrecise)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onHostStarted()
                Lifecycle.Event.ON_STOP -> viewModel.onHostStopped()
                Lifecycle.Event.ON_RESUME -> {
                    hasPermission = hasLocationPermission(context)
                    hasPrecise = hasPreciseLocationPermission(context)
                    // Back from the app settings with the permission granted: finish the switch to GPS.
                    if (hasPermission && pendingGpsSwitch) {
                        pendingGpsSwitch = false
                        viewModel.setLocationPermission(hasPermission, hasPrecise)
                        viewModel.setMockMode(false)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            viewModel.onHostStarted()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val requestGps: () -> Unit = {
        if (hasLocationPermission(context)) {
            hasPermission = true
            viewModel.setLocationPermission(true, hasPreciseLocationPermission(context))
            viewModel.setMockMode(false)
        } else {
            pendingGpsSwitch = true
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
            )
        }
    }

    val paletteConfig = state.themeConfig?.hud ?: HudPalette.Fallback
    ViceNavTheme(palette = paletteConfig) {
        DriveScreen(
            state = state,
            mapController = viewModel.mapController,
            actions = DriveActions(
                onRecenter = recenterWithLocationCheck,
                onResetNorth = viewModel::resetNorth,
                onUserGesture = viewModel::onUserGesture,
                onMapLongPress = viewModel::onMapLongPress,
                onPoiSelected = viewModel::onPoiSelected,
                onPoiCleared = viewModel::clearPoiSelection,
                onPoiDirections = viewModel::navigateToSelectedPoi,
                onTogglePoiIcons = viewModel::setPoiIconsEnabled,
                onSelectGps = requestGps,
                onSelectMock = { viewModel.setMockMode(true) },
                onSelectThemeMode = viewModel::setThemeMode,
                onSelectVoiceMode = viewModel::setVoiceMode,
                onCycleVoiceMode = viewModel::cycleVoiceMode,
                onTogglePreviewOverview = viewModel::togglePreviewOverview,
                onToggleCameraSwitchAnimation = viewModel::setCameraSwitchAnimation,
                onToggleOverview = viewModel::toggleOverviewMode,
                onStartSimulation = { viewModel.setMockMode(true) },
                onOpenSearch = { viewModel.openSearch(openKeyboard = true) },
                onCloseSearch = viewModel::closeSearch,
                onQueryChange = viewModel::onQueryChange,
                onSelectCategory = viewModel::searchQuickCategory,
                onSelectDestination = { viewModel.selectSearchSuggestion(it) },
                onSubmitSearch = viewModel::submitSearch,
                onSetSearchResultsOnMap = viewModel::setSearchResultsOnMap,
                onSelectRecent = viewModel::selectRecentDestination,
                onRemoveRecent = viewModel::removeRecentDestination,
                onStartNavigation = startNavigationWithPreciseLocation,
                onRetryRouting = viewModel::retryRouting,
                onExitNavigation = viewModel::exitNavigation,
                onSelectRouteOption = viewModel::selectRouteOption,
                onAddStop = viewModel::openWaypointSearch,
                onRemoveStop = viewModel::removeStop,
                onOpenNavigationStopSearch = viewModel::openNavigationStopSearch,
                onSelectTravelMode = viewModel::setTravelMode,
                onToggleAvoidTolls = viewModel::toggleAvoidTolls,
                onToggleAvoidMotorways = viewModel::toggleAvoidMotorways,
                onSetMapLayerMode = viewModel::setMapLayerMode,
                onToggleSavePoi = viewModel::toggleSavePoi,
                onSelectSavedPlace = viewModel::selectSavedPlace,
                onPickHomeOrWork = viewModel::openSavedPlacePicker,
                onRemoveSavedPlace = viewModel::removeSavedPlace,
                onOpenOfflineMaps = viewModel::openOfflineMaps,
                onCloseOfflineMaps = viewModel::closeOfflineMaps,
                onOfflineRadiusChange = viewModel::setOfflineRadius,
                onDownloadOfflineArea = viewModel::downloadOfflineArea,
                onDeleteOfflineRegion = viewModel::deleteOfflineRegion,
                onToggleSortByDistance = viewModel::toggleSortByDistance,
                onSearchThisArea = viewModel::searchThisArea,
                onSelectCategorySuggestion = viewModel::selectCategorySuggestion,
                onToggleOpenNow = viewModel::toggleOpenNow,
                onOpenParkingSearch = viewModel::openParkingSearch,
                onAcceptFasterRoute = viewModel::acceptFasterRoute,
                onDismissFasterRoute = viewModel::dismissFasterRoute,
                onOpenTripHistory = viewModel::openTripHistory,
                onCloseTripHistory = viewModel::closeTripHistory,
                onClearTripHistory = viewModel::clearTripHistory,
                onToggleBuildings3d = viewModel::setBuildings3d,
                onSelectLanguage = viewModel::setLanguage,
                onSelectVoiceVolume = viewModel::setVoiceVolume,
                onClearSearchHistory = viewModel::clearSearchHistory,
                onRetrySearch = viewModel::retrySearch,
                onRenameSavedPlace = viewModel::renameSavedPlace,
                onResumeTrip = viewModel::resumeTrip,
                onDismissResumeTrip = viewModel::dismissResumableTrip,
                onDeleteTrip = viewModel::deleteTrip,
                onNavigateToTrip = viewModel::navigateToTrip,
                onResumeOfflineRegion = viewModel::resumeOfflineRegion,
                onCancelOfflineDownload = viewModel::cancelOfflineDownload,
                onClearOfflineCache = viewModel::clearOfflineCache,
                onCameraSwitchFinished = viewModel::onCameraSwitchFinished,
            ),
        )
        permissionPrompt?.let { prompt ->
            BackHandler { permissionPrompt = null }
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { permissionPrompt = null },
                        ),
                )
                PermissionSettingsCard(
                    message = when (prompt) {
                        PermissionPrompt.LOCATION ->
                            L10n.t("Per usare il GPS consenti la posizione nelle impostazioni dell'app.")
                        PermissionPrompt.PRECISE_LOCATION ->
                            L10n.t("Per la navigazione serve la posizione precisa. Attivala nelle impostazioni dell'app.")
                    },
                    onOpenSettings = {
                        permissionPrompt = null
                        // Completed on return, if the permission was granted there.
                        if (prompt == PermissionPrompt.LOCATION) pendingGpsSwitch = true
                        openAppSettings(context)
                    },
                    onDismiss = { permissionPrompt = null },
                    modifier = Modifier
                        .safeDrawingPadding()
                        .padding(horizontal = 24.dp)
                        .widthIn(max = 420.dp),
                )
            }
        }
    }
}

/** Reason why the user is sent to the app settings. */
private enum class PermissionPrompt { LOCATION, PRECISE_LOCATION }

class DriveActions(
    val onRecenter: () -> Unit,
    val onResetNorth: () -> Unit,
    val onUserGesture: () -> Unit,
    val onMapLongPress: (GeoPoint) -> Unit,
    val onPoiSelected: (PoiSelection) -> Unit,
    val onPoiCleared: () -> Unit,
    val onPoiDirections: () -> Unit,
    val onTogglePoiIcons: (Boolean) -> Unit,
    val onSelectGps: () -> Unit,
    val onSelectMock: () -> Unit,
    val onSelectThemeMode: (ThemeMode) -> Unit,
    val onSelectVoiceMode: (VoiceGuidanceMode) -> Unit,
    val onCycleVoiceMode: () -> Unit,
    val onTogglePreviewOverview: () -> Unit,
    val onToggleCameraSwitchAnimation: (Boolean) -> Unit,
    val onToggleOverview: () -> Unit,
    val onStartSimulation: () -> Unit,
    val onOpenSearch: () -> Unit,
    val onCloseSearch: () -> Unit,
    val onQueryChange: (String) -> Unit,
    val onSelectCategory: (QuickSearchCategory) -> Unit,
    val onSelectDestination: (PlaceSuggestion) -> Unit,
    val onSubmitSearch: () -> Unit,
    val onSetSearchResultsOnMap: (Boolean) -> Unit,
    val onSelectRecent: (RecentDestination) -> Unit,
    val onRemoveRecent: (String) -> Unit,
    val onStartNavigation: () -> Unit,
    val onRetryRouting: () -> Unit,
    val onExitNavigation: () -> Unit,
    val onSelectRouteOption: (Int) -> Unit,
    val onAddStop: () -> Unit,
    val onRemoveStop: (Int) -> Unit,
    val onOpenNavigationStopSearch: () -> Unit,
    val onSelectTravelMode: (TravelMode) -> Unit,
    val onToggleAvoidTolls: () -> Unit,
    val onToggleAvoidMotorways: () -> Unit,
    val onSetMapLayerMode: (MapLayerMode) -> Unit,
    val onToggleSavePoi: (PoiSelection) -> Unit,
    val onSelectSavedPlace: (SavedPlace) -> Unit,
    val onPickHomeOrWork: (SavedPlaceKind) -> Unit,
    val onRemoveSavedPlace: (SavedPlace) -> Unit,
    val onOpenOfflineMaps: () -> Unit,
    val onCloseOfflineMaps: () -> Unit,
    val onOfflineRadiusChange: (Float) -> Unit,
    val onDownloadOfflineArea: (GeoPoint) -> Unit,
    val onDeleteOfflineRegion: (String) -> Unit,
    val onToggleSortByDistance: () -> Unit,
    val onSearchThisArea: () -> Unit = {},
    val onSelectCategorySuggestion: (String) -> Unit = {},
    val onToggleOpenNow: () -> Unit = {},
    val onOpenParkingSearch: () -> Unit = {},
    val onAcceptFasterRoute: () -> Unit = {},
    val onDismissFasterRoute: () -> Unit = {},
    val onOpenTripHistory: () -> Unit = {},
    val onCloseTripHistory: () -> Unit = {},
    val onClearTripHistory: () -> Unit = {},
    val onToggleBuildings3d: (Boolean) -> Unit = {},
    val onSelectLanguage: (AppLanguage) -> Unit = {},
    val onSelectVoiceVolume: (Float) -> Unit = {},
    val onClearSearchHistory: () -> Unit = {},
    val onRetrySearch: () -> Unit = {},
    val onRenameSavedPlace: (SavedPlace, String) -> Unit = { _, _ -> },
    val onResumeTrip: () -> Unit = {},
    val onDismissResumeTrip: () -> Unit = {},
    val onDeleteTrip: (String) -> Unit = {},
    val onNavigateToTrip: (TripRecord) -> Unit = {},
    val onResumeOfflineRegion: (OfflineRegion) -> Unit = {},
    val onCancelOfflineDownload: () -> Unit = {},
    val onClearOfflineCache: () -> Unit = {},
    val onCameraSwitchFinished: (Int) -> Unit = {},
)

/**
 * Full-screen map with Google Maps ergonomics and GTA 6 minimal aesthetics, supporting all 5
 * states (Explore, Searching, RoutePreview, Navigating, Arrived) in both Portrait and Landscape.
 */
@Composable
fun DriveScreen(
    state: DriveUiState,
    mapController: MapController,
    actions: DriveActions,
    modifier: Modifier = Modifier,
) {
    val palette = LocalVicePalette.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val searchFocusRequester = remember { FocusRequester() }

    var settingsOpen by remember { mutableStateOf(false) }
    var layersOpen by remember { mutableStateOf(false) }
    var poiCardHeightPx by remember { mutableIntStateOf(0) }
    var bottomCardHeightPx by remember { mutableIntStateOf(0) }

    val nav = state.navigation
    val view = LocalView.current
    val useDarkStatusIcons = state.theme?.config?.id == ThemeRepository.DAY_THEME_ID &&
        state.offline == null &&
        (nav is NavigationUiState.RoutePreview || nav is NavigationUiState.Arrived)
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = useDarkStatusIcons
    }
    LaunchedEffect(nav::class) {
        if (nav !is NavigationUiState.Explore) {
            settingsOpen = false
            layersOpen = false
        }
    }
    LaunchedEffect(nav) {
        if (nav is NavigationUiState.Searching && nav.openKeyboard) {
            runCatching { searchFocusRequester.requestFocus() }
        }
    }

    val backAction = backActionFor(
        nav = nav,
        offlineMapsOpen = state.offline != null,
        tripHistoryOpen = state.tripHistoryOpen,
        settingsOpen = settingsOpen,
        layersOpen = layersOpen,
        poiSelected = state.selectedPoi != null,
    )
    BackHandler(enabled = backAction != null) {
        when (backAction) {
            BackAction.CLOSE_OFFLINE_MAPS -> actions.onCloseOfflineMaps()
            BackAction.CLOSE_TRIP_HISTORY -> actions.onCloseTripHistory()
            BackAction.CLOSE_SETTINGS -> settingsOpen = false
            BackAction.CLOSE_LAYERS -> layersOpen = false
            BackAction.CLOSE_POI_CARD -> actions.onPoiCleared()
            BackAction.CLOSE_SEARCH -> {
                focusManager.clearFocus()
                actions.onCloseSearch()
            }
            BackAction.EXIT_NAVIGATION -> actions.onExitNavigation()
            BackAction.LEAVE_OVERVIEW -> actions.onToggleOverview()
            BackAction.MOVE_TO_BACKGROUND -> (view.context as? Activity)?.moveTaskToBack(true)
            null -> Unit
        }
    }

    val statusBarTop = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val navBarBottom = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }

    // Inner safe rectangle excluding top banners, bottom bars and side edges for the off-screen
    // pink waypoint dot and route bounds framing.
    val safeTop = when (nav) {
        is NavigationUiState.Navigating -> if (isLandscape) statusBarTop + 20.dp else statusBarTop + 148.dp
        is NavigationUiState.RoutePreview -> statusBarTop + 80.dp
        else -> statusBarTop + 120.dp
    }
    val safeBottom = when (nav) {
        is NavigationUiState.RoutePreview -> if (isLandscape) {
            navBarBottom + 24.dp
        } else {
            // The card height depends on stops, options, weather and font size.
            val card = with(density) { bottomCardHeightPx.toDp() } + 24.dp
            val room = configuration.screenHeightDp.dp - safeTop - 140.dp
            navBarBottom + minOf(card, room).coerceAtLeast(200.dp)
        }
        is NavigationUiState.Navigating -> if (isLandscape) navBarBottom + 24.dp else navBarBottom + 104.dp
        else -> {
            // An open place card covers the bottom: keep the place above it, as far as the screen allows.
            val card = if (state.selectedPoi != null) with(density) { poiCardHeightPx.toDp() } + 24.dp else 0.dp
            val room = configuration.screenHeightDp.dp - safeTop - 188.dp
            navBarBottom + minOf(card, room).coerceAtLeast(90.dp)
        }
    }
    val safeLeft = if (isLandscape && (nav is NavigationUiState.Navigating || nav is NavigationUiState.RoutePreview)) {
        360.dp
    } else {
        20.dp
    }
    val safeRight = if (nav is NavigationUiState.Navigating) 68.dp else 20.dp

    val horizontalInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)

    // Outlives the map, which leaves the screen while the offline maps are open.
    val handledMapRequests = remember {
        HandledRequests(
            cameraSwitch = state.cameraSwitch?.seq ?: 0,
            northReset = state.northResetSeq,
            overview = state.overviewSeq,
            poiFocus = state.poiFocusSeq,
            searchFrame = state.searchResultsFrameSeq,
        )
    }

    Box(modifier = modifier.fillMaxSize().background(palette.background)) {
        val offlineState = state.offline
        if (offlineState != null) {
            OfflineMapsScreen(
                theme = state.theme,
                offline = offlineState,
                initialCenter = remember(mapController) { currentCenter(state, mapController) },
                onClose = actions.onCloseOfflineMaps,
                onRadiusChange = actions.onOfflineRadiusChange,
                onDownload = actions.onDownloadOfflineArea,
                onDeleteRegion = actions.onDeleteOfflineRegion,
                onResumeRegion = actions.onResumeOfflineRegion,
                onCancelDownload = actions.onCancelOfflineDownload,
                onClearCache = actions.onClearOfflineCache,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
        MapPanel(
            theme = state.theme,
            controller = mapController,
            routeOverlay = state.routeOverlay,
            northResetSeq = state.northResetSeq,
            overviewSeq = state.overviewSeq,
            cameraSwitch = state.cameraSwitch,
            poiIconsEnabled = state.poiIconsEnabled,
            poiLabelsEnabled = true,
            // The driving camera sits at zoom 15.8-17.8: show names from 15.5 so they do not vanish.
            poiLabelMinZoom = if (nav is NavigationUiState.Navigating || nav is NavigationUiState.Arrived) {
                NAV_POI_LABEL_MIN_ZOOM
            } else {
                DEFAULT_POI_LABEL_MIN_ZOOM
            },
            poiClickEnabled = nav is NavigationUiState.Explore,
            selectedPoi = state.selectedPoi,
            poiFocusSeq = state.poiFocusSeq,
            onPoiSelected = actions.onPoiSelected,
            onPoiCleared = actions.onPoiCleared,
            attributionTint = palette.muted.toArgb(),
            onUserGesture = actions.onUserGesture,
            onMapLongPress = actions.onMapLongPress,
            mapLayerMode = state.mapLayerMode,
            onSelectRouteOption = actions.onSelectRouteOption,
            vehicleAccuracyMeters = state.vehicle?.accuracy,
            showHeadingCone = nav is NavigationUiState.Explore,
            showScaleBar = nav is NavigationUiState.Explore,
            searchPins = (nav as? NavigationUiState.Searching)?.visibleSuggestions().orEmpty(),
            buildings3d = state.buildings3d,
            speedCameras = if (nav is NavigationUiState.Navigating || nav is NavigationUiState.Searching) {
                state.speedCameras
            } else {
                emptyList()
            },
            searchResultsFrameSeq = state.searchResultsFrameSeq,
            onSearchPinSelected = actions.onSelectDestination,
            modifier = Modifier.fillMaxSize(),
            safeTop = safeTop,
            safeBottom = safeBottom,
            safeLeft = safeLeft,
            safeRight = safeRight,
            onCameraSwitchFinished = actions.onCameraSwitchFinished,
            handled = handledMapRequests,
            previewActive = nav is NavigationUiState.RoutePreview,
            vehicleBottomInset = if (nav is NavigationUiState.Arrived) {
                navBarBottom + with(density) { bottomCardHeightPx.toDp() } + 12.dp
            } else {
                0.dp
            },
            routeOverviewActive = (nav as? NavigationUiState.RoutePreview)?.isOverviewMode == true ||
                (nav as? NavigationUiState.Navigating)?.isOverviewMode == true,
            // Between the speedometer and the recenter button, above the bar or card at the bottom.
            attributionGravity = if (nav is NavigationUiState.Explore || nav is NavigationUiState.Searching || isLandscape) {
                Gravity.BOTTOM or Gravity.END
            } else {
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            },
            attributionBottom = when {
                isLandscape -> null
                nav is NavigationUiState.Navigating -> navBarBottom + 96.dp
                nav is NavigationUiState.RoutePreview || nav is NavigationUiState.Arrived ->
                    navBarBottom + with(density) { bottomCardHeightPx.toDp() } + 20.dp
                else -> null
            },
        )

        // Subtle vertical gradient in top 72 dp (only in EXPLORE) for Android status bar legibility.
        if (nav is NavigationUiState.Explore) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(statusBarTop + 72.dp)
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.45f),
                            1f to Color.Transparent,
                        ),
                    ),
            )
        }

        if (!state.isDriving) {
            PermissionCard(
                onEnableGps = actions.onSelectGps,
                onStartSimulation = actions.onStartSimulation,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp)
                    .widthIn(max = 420.dp),
            )
        } else {
            // Tap-outside scrim closes Settings/Layers dropdown or the search results list (NOT map-pins mode).
            if (settingsOpen || layersOpen || (nav is NavigationUiState.Searching && !nav.showResultsOnMap)) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                settingsOpen = false
                                layersOpen = false
                                if (nav is NavigationUiState.Searching) {
                                    focusManager.clearFocus()
                                    actions.onCloseSearch()
                                }
                            },
                        ),
                )
            }

            when (nav) {
                // Not composed under the full-screen history, so screen readers cannot reach it.
                is NavigationUiState.Explore -> if (!state.tripHistoryOpen) {
                    ExploreOverlay(
                        state = state,
                        mapController = mapController,
                        actions = actions,
                        settingsOpen = settingsOpen,
                        layersOpen = layersOpen,
                        isLandscape = isLandscape,
                        horizontalInsets = horizontalInsets,
                        onToggleSettings = {
                            layersOpen = false
                            settingsOpen = !settingsOpen
                        },
                        onToggleLayers = {
                            settingsOpen = false
                            layersOpen = !layersOpen
                        },
                        onCloseLayers = { layersOpen = false },
                        poiCardHeightPx = poiCardHeightPx,
                        onPoiCardHeight = { poiCardHeightPx = it },
                    )
                }
                is NavigationUiState.Searching -> SearchingOverlay(
                    state = state,
                    searching = nav,
                    mapController = mapController,
                    onSearchThisArea = actions.onSearchThisArea,
                    onSelectCategorySuggestion = actions.onSelectCategorySuggestion,
                    onToggleOpenNow = actions.onToggleOpenNow,
                    actions = actions,
                    recents = state.recentDestinations,
                    savedPlaces = state.savedPlaces,
                    isLandscape = isLandscape,
                    horizontalInsets = horizontalInsets,
                    focusRequester = searchFocusRequester,
                    onBack = {
                        focusManager.clearFocus()
                        actions.onCloseSearch()
                    },
                    onQueryChange = actions.onQueryChange,
                    onSubmitSearch = {
                        focusManager.clearFocus()
                        actions.onSubmitSearch()
                    },
                    onSetSearchResultsOnMap = { onMap ->
                        if (onMap) focusManager.clearFocus()
                        actions.onSetSearchResultsOnMap(onMap)
                    },
                    onSelectSuggestion = { suggestion ->
                        focusManager.clearFocus()
                        actions.onSelectDestination(suggestion)
                    },
                    onSelectRecent = { recent ->
                        focusManager.clearFocus()
                        actions.onSelectRecent(recent)
                    },
                    onRemoveRecent = actions.onRemoveRecent,
                    onSelectSavedPlace = { place ->
                        focusManager.clearFocus()
                        actions.onSelectSavedPlace(place)
                    },
                    onPickHomeOrWork = actions.onPickHomeOrWork,
                    onRemoveSavedPlace = actions.onRemoveSavedPlace,
                    onSelectAlongRouteCategory = actions.onSelectCategory,
                    onToggleSort = actions.onToggleSortByDistance,
                    onRecenter = actions.onRecenter,
                    onPoiDirections = actions.onPoiDirections,
                    onPoiCleared = actions.onPoiCleared,
                    onToggleSavePoi = actions.onToggleSavePoi,
                    poiCardHeightPx = poiCardHeightPx,
                    onPoiCardHeight = { poiCardHeightPx = it },
                )
                is NavigationUiState.RoutePreview -> RoutePreviewOverlay(
                    preview = nav,
                    isLandscape = isLandscape,
                    horizontalInsets = horizontalInsets,
                    onStart = actions.onStartNavigation,
                    onRetry = actions.onRetryRouting,
                    onCancel = actions.onExitNavigation,
                    onSelectRouteOption = actions.onSelectRouteOption,
                    onAddStop = actions.onAddStop,
                    onRemoveStop = actions.onRemoveStop,
                    onSelectTravelMode = actions.onSelectTravelMode,
                    onTogglePreviewOverview = actions.onTogglePreviewOverview,
                    avoidTolls = state.avoidTolls,
                    avoidMotorways = state.avoidMotorways,
                    onToggleAvoidTolls = actions.onToggleAvoidTolls,
                    onToggleAvoidMotorways = actions.onToggleAvoidMotorways,
                    onCardHeight = { bottomCardHeightPx = it },
                )
                is NavigationUiState.Navigating -> NavigatingOverlay(
                    state = state,
                    navigating = nav,
                    mapController = mapController,
                    actions = actions,
                    isLandscape = isLandscape,
                    horizontalInsets = horizontalInsets,
                )
                is NavigationUiState.Arrived -> ArrivedOverlay(
                    arrived = nav,
                    speedKmh = state.vehicle?.speedKmh ?: 0f,
                    mapController = mapController,
                    isLandscape = isLandscape,
                    horizontalInsets = horizontalInsets,
                    onResetNorth = actions.onResetNorth,
                    onFinish = actions.onExitNavigation,
                    onCardHeight = { bottomCardHeightPx = it },
                )
            }
        }

        if (state.theme == null) {
            Box(
                modifier = Modifier.fillMaxSize().background(palette.background),
                contentAlignment = Alignment.Center,
            ) {
                HudLabel(text = "ViceNav", fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = 6.sp)
            }
        }
        }
        if (state.tripHistoryOpen) {
            TripHistoryScreen(
                trips = state.trips,
                onClose = actions.onCloseTripHistory,
                onClear = actions.onClearTripHistory,
                onDelete = actions.onDeleteTrip,
                onNavigate = actions.onNavigateToTrip,
            )
        }
        state.notice?.let { text ->
            NoticeBanner(
                text = text,
                modifier = Modifier
                    .align(Alignment.Center)
                    .windowInsetsPadding(horizontalInsets)
                    .padding(horizontal = 24.dp)
                    .widthIn(max = 420.dp),
            )
        }
    }
}

@Composable
private fun ExploreOverlay(
    state: DriveUiState,
    mapController: MapController,
    actions: DriveActions,
    settingsOpen: Boolean,
    layersOpen: Boolean,
    isLandscape: Boolean,
    horizontalInsets: WindowInsets,
    onToggleSettings: () -> Unit,
    onToggleLayers: () -> Unit,
    onCloseLayers: () -> Unit,
    poiCardHeightPx: Int,
    onPoiCardHeight: (Int) -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        val selectedPoi = state.selectedPoi
        val resumable = state.resumableTrip.takeIf { !settingsOpen }
        val liftForPoiCard = selectedPoi != null && !isLandscape
        val density = LocalDensity.current
        val poiCardLift = if (selectedPoi != null) {
            with(density) { poiCardHeightPx.toDp() } + 22.dp
        } else {
            0.dp
        }

        // Top search bar + quick POI chips + optional settings panel.
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .then(if (isLandscape) Modifier.widthIn(max = 420.dp) else Modifier.fillMaxWidth())
                .statusBarsPadding()
                .windowInsetsPadding(horizontalInsets)
                .padding(top = 12.dp),
        ) {
            ExploreSearchBar(
                settingsOpen = settingsOpen,
                onOpenSearch = actions.onOpenSearch,
                onSettingsClick = onToggleSettings,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
            if (settingsOpen) {
                QuickSettingsPanel(
                    isMockMode = state.isMockMode,
                    onSelectGps = actions.onSelectGps,
                    onSelectMock = actions.onSelectMock,
                    themeMode = state.themeMode,
                    onSelectThemeMode = actions.onSelectThemeMode,
                    voiceMode = state.voiceMode,
                    onSelectVoiceMode = actions.onSelectVoiceMode,
                    poiIconsEnabled = state.poiIconsEnabled,
                    onTogglePoiIcons = actions.onTogglePoiIcons,
                    cameraSwitchAnimation = state.cameraSwitchAnimation,
                    onToggleCameraSwitchAnimation = actions.onToggleCameraSwitchAnimation,
                    onOpenOfflineMaps = actions.onOpenOfflineMaps,
                    buildings3d = state.buildings3d,
                    onToggleBuildings3d = actions.onToggleBuildings3d,
                    onOpenTripHistory = {
                        onToggleSettings()
                        actions.onOpenTripHistory()
                    },
                    language = state.language,
                    onSelectLanguage = actions.onSelectLanguage,
                    voiceVolume = state.voiceVolume,
                    onSelectVoiceVolume = actions.onSelectVoiceVolume,
                    modifier = Modifier
                        .align(Alignment.End)
                        .padding(top = 6.dp, end = 12.dp),
                )
            } else {
                Spacer(modifier = Modifier.height(1.dp))
                QuickCategoryRow(onSelectCategory = actions.onSelectCategory)
            }
        }

        if (!settingsOpen) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .windowInsetsPadding(horizontalInsets)
                    .padding(top = 114.dp, end = 12.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MapLayersButton(
                    layersOpen = layersOpen,
                    onClick = onToggleLayers,
                )
                if (layersOpen) {
                    MapLayersPanel(
                        selected = state.mapLayerMode,
                        onSelect = { mode ->
                            actions.onSetMapLayerMode(mode)
                            onCloseLayers()
                        },
                    )
                }
            }
        }

        // Right action column: Recenter button (88 dp from bottom, 12 dp from right).
        RecenterButton(
            onClick = actions.onRecenter,
            description = L10n.t("Ricentra la camera sul veicolo"),
            following = state.isFollowingCamera,
            highlightBorder = !state.isFollowingCamera,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .windowInsetsPadding(horizontalInsets)
                .padding(end = 12.dp, bottom = if (liftForPoiCard) poiCardLift else if (resumable != null) 124.dp else 88.dp),
        )

        // Bottom-left: Speedometer stacked 10 dp above upright North compass (52 dp from safe bottom).
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .windowInsetsPadding(horizontalInsets)
                .padding(start = 16.dp, bottom = if (liftForPoiCard) poiCardLift else if (resumable != null) 124.dp else 52.dp),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Speedometer(speedKmh = state.vehicle?.speedKmh ?: 0f)
            MapNorthBadge(controller = mapController, onClick = actions.onResetNorth)
        }

        // Bottom center: minimal floating stats line, replaced by the POI mini-card when a POI is tapped.
        if (selectedPoi == null) {
            TripStatsLine(
                stats = state.stats,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp),
            )
            if (resumable != null) {
                ResumeTripCard(
                    trip = resumable,
                    onResume = actions.onResumeTrip,
                    onDismiss = actions.onDismissResumeTrip,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .windowInsetsPadding(horizontalInsets)
                        .padding(start = 12.dp, end = 12.dp, bottom = 40.dp)
                        .widthIn(max = 520.dp),
                )
            }
        } else {
            val distance = state.vehicle?.let { vehicle ->
                GeoPoint(vehicle.lat, vehicle.lon).distanceTo(selectedPoi.location)
            }
            val isSaved = state.savedPlaces.findFavorite(selectedPoi.osmRef, selectedPoi.name, selectedPoi.location) != null
            PoiCard(
                poi = selectedPoi,
                distanceMeters = distance,
                details = state.poiDetails,
                isSaved = isSaved,
                onToggleSave = { actions.onToggleSavePoi(selectedPoi) },
                onDirections = actions.onPoiDirections,
                onClose = actions.onPoiCleared,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .windowInsetsPadding(horizontalInsets)
                    .padding(horizontal = 12.dp, vertical = 12.dp)
                    .widthIn(max = if (isLandscape) 420.dp else 520.dp)
                    .onSizeChanged { onPoiCardHeight(it.height) },
                maxHeight = if (isLandscape) 220.dp else 450.dp,
            )
        }
    }
}

@Composable
private fun SearchingOverlay(
    state: DriveUiState,
    searching: NavigationUiState.Searching,
    mapController: MapController,
    onSearchThisArea: () -> Unit,
    onSelectCategorySuggestion: (String) -> Unit,
    onToggleOpenNow: () -> Unit,
    actions: DriveActions,
    recents: List<RecentDestination>,
    savedPlaces: List<SavedPlace>,
    isLandscape: Boolean,
    horizontalInsets: WindowInsets,
    focusRequester: FocusRequester,
    onBack: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: () -> Unit,
    onSetSearchResultsOnMap: (Boolean) -> Unit,
    onSelectSuggestion: (PlaceSuggestion) -> Unit,
    onSelectRecent: (RecentDestination) -> Unit,
    onRemoveRecent: (String) -> Unit,
    onSelectSavedPlace: (SavedPlace) -> Unit,
    onPickHomeOrWork: (SavedPlaceKind) -> Unit,
    onRemoveSavedPlace: (SavedPlace) -> Unit,
    onSelectAlongRouteCategory: (QuickSearchCategory) -> Unit,
    onToggleSort: () -> Unit,
    onRecenter: () -> Unit,
    onPoiDirections: () -> Unit,
    onPoiCleared: () -> Unit,
    onToggleSavePoi: (PoiSelection) -> Unit,
    poiCardHeightPx: Int,
    onPoiCardHeight: (Int) -> Unit,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var renaming by remember { mutableStateOf<SavedPlace?>(null) }
    renaming?.let { place ->
        RenamePlaceDialog(
            place = place,
            onConfirm = { name -> actions.onRenameSavedPlace(place, name) },
            onDismiss = { renaming = null },
        )
    }
    LaunchedEffect(searching.showResultsOnMap) {
        if (searching.showResultsOnMap) {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }
    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val recognized = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
        if (!recognized.isNullOrBlank()) onQueryChange(recognized)
    }
    val startVoiceInput: () -> Unit = {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, speechLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PROMPT, L10n.t("Cerca destinazione"))
        }
        runCatching { voiceLauncher.launch(intent) }.onFailure {
            Toast.makeText(context, L10n.t("Riconoscimento vocale non disponibile su questo telefono"), Toast.LENGTH_SHORT).show()
        }
        Unit
    }
    val placeholder = when {
        searching.savedPlacePickerKind == SavedPlaceKind.HOME -> L10n.t("Imposta indirizzo Casa...")
        searching.savedPlacePickerKind == SavedPlaceKind.WORK -> L10n.t("Imposta indirizzo Lavoro...")
        searching.addStopDuringNavigation -> L10n.t("Cerca lungo il percorso...")
        searching.addStopMode -> L10n.t("Cerca tappa...")
        else -> L10n.t("Cerca destinazione...")
    }
    if (searching.showResultsOnMap) {
        val selectedPoi = state.selectedPoi
        val density = LocalDensity.current
        val poiCardLift = if (selectedPoi != null && !isLandscape) {
            with(density) { poiCardHeightPx.toDp() } + 22.dp
        } else {
            24.dp
        }
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .then(if (isLandscape) Modifier.widthIn(max = 420.dp) else Modifier.fillMaxWidth())
                    .statusBarsPadding()
                    .windowInsetsPadding(horizontalInsets)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            ) {
                ActiveSearchBar(
                    query = searching.query,
                    isLoading = searching.isLoading,
                    onQueryChange = onQueryChange,
                    onBack = onBack,
                    onSearchAction = onSubmitSearch,
                    onVoiceInput = startVoiceInput,
                    focusRequester = focusRequester,
                    placeholder = placeholder,
                )
                if (searching.errorMessage != null || (searching.noResults && !searching.isLoading)) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(HudStyle.PanelShape)
                            .background(HudStyle.SurfacePanel)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        HudLabel(
                            text = searching.errorMessage ?: L10n.t("Nessun risultato trovato"),
                            color = HudStyle.Muted,
                            fontSize = 11.sp,
                        )
                    }
                }
                // Google Maps style: after panning the map away, offer to search the visible area.
                val cameraState = mapController.camera.collectAsState()
                val anchor = searching.searchAnchor
                val showSearchArea by remember(anchor) {
                    derivedStateOf {
                        val camera = cameraState.value
                        anchor != null &&
                            GeoPoint(camera.lat, camera.lon).distanceTo(anchor) > searchAreaThresholdMeters(camera.lat, camera.zoom)
                    }
                }
                if (searching.suggestions.size > 1 && !searching.parkingForDestination) {
                    HudToggleChip(label = L10n.t("Aperto ora"), selected = searching.openNowOnly, onClick = onToggleOpenNow)
                }
                if (showSearchArea && !searching.isLoading && !searching.addStopDuringNavigation) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .clip(HudStyle.ChipShape)
                            .background(HudStyle.SurfacePanel)
                            .border(1.dp, HudStyle.Pink, HudStyle.ChipShape)
                            .clickable(role = Role.Button, onClick = onSearchThisArea)
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        HudLabel(
                            text = L10n.t("CERCA IN QUESTA ZONA"),
                            color = HudStyle.Text,
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            RecenterButton(
                onClick = onRecenter,
                description = L10n.t("Ricentra la camera sul veicolo"),
                following = state.isFollowingCamera,
                highlightBorder = !state.isFollowingCamera,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .windowInsetsPadding(horizontalInsets)
                    .padding(end = 12.dp, bottom = poiCardLift),
            )

            if (selectedPoi != null) {
                val distance = state.vehicle?.let { vehicle ->
                    GeoPoint(vehicle.lat, vehicle.lon).distanceTo(selectedPoi.location)
                }
                val isSaved = savedPlaces.findFavorite(selectedPoi.osmRef, selectedPoi.name, selectedPoi.location) != null
                PoiCard(
                    poi = selectedPoi,
                    distanceMeters = distance,
                    details = state.poiDetails,
                    isSaved = isSaved,
                    onToggleSave = { onToggleSavePoi(selectedPoi) },
                    onDirections = onPoiDirections,
                    onClose = onPoiCleared,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .windowInsetsPadding(horizontalInsets)
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                        .widthIn(max = if (isLandscape) 420.dp else 520.dp)
                        .onSizeChanged { onPoiCardHeight(it.height) },
                    maxHeight = if (isLandscape) 220.dp else 450.dp,
                )
            } else if (searching.suggestions.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .navigationBarsPadding()
                        .windowInsetsPadding(horizontalInsets)
                        .padding(start = 12.dp, bottom = 24.dp)
                        .clip(HudStyle.PanelShape)
                        .background(HudStyle.SurfacePanel)
                        .border(1.dp, HudStyle.Pink, HudStyle.PanelShape)
                        .clickable(role = Role.Button, onClick = { onSetSearchResultsOnMap(false) })
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    HudLabel(
                        text = L10n.f("Visualizza elenco ({0})", searching.visibleSuggestions().size),
                        color = HudStyle.Text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    } else {
        Column(
            modifier = Modifier
                .then(if (isLandscape) Modifier.widthIn(max = 420.dp) else Modifier.fillMaxWidth())
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .windowInsetsPadding(horizontalInsets)
                .padding(horizontal = 12.dp, vertical = 12.dp),
        ) {
            ActiveSearchBar(
                query = searching.query,
                isLoading = searching.isLoading,
                onQueryChange = onQueryChange,
                onBack = onBack,
                onSearchAction = onSubmitSearch,
                onVoiceInput = startVoiceInput,
                focusRequester = focusRequester,
                placeholder = placeholder,
            )
            Spacer(modifier = Modifier.height(6.dp))
            SearchResultsDropdown(
                searching = searching,
                recents = recents,
                savedPlaces = savedPlaces,
                onSelectSuggestion = onSelectSuggestion,
                onSelectRecent = onSelectRecent,
                onRemoveRecent = onRemoveRecent,
                onSelectSavedPlace = onSelectSavedPlace,
                onPickHomeOrWork = onPickHomeOrWork,
                onRemoveSavedPlace = onRemoveSavedPlace,
                onSelectAlongRouteCategory = onSelectAlongRouteCategory,
                onToggleSort = onToggleSort,
                onSelectCategorySuggestion = onSelectCategorySuggestion,
                onToggleOpenNow = onToggleOpenNow,
                recentSearches = state.recentSearches,
                onSelectRecentSearch = { text ->
                    focusManager.clearFocus()
                    onQueryChange(text)
                    onSubmitSearch()
                },
                onClearHistory = actions.onClearSearchHistory,
                onRenameSavedPlace = { renaming = it },
                onRetry = actions.onRetrySearch,
                onShowOnMap = if (searching.suggestions.size > 1 && searching.savedPlacePickerKind == null) {
                    { onSetSearchResultsOnMap(true) }
                } else {
                    null
                },
            )
        }
    }
}

@Composable
private fun RoutePreviewOverlay(
    preview: NavigationUiState.RoutePreview,
    isLandscape: Boolean,
    horizontalInsets: WindowInsets,
    onStart: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onSelectRouteOption: (Int) -> Unit,
    onAddStop: () -> Unit,
    onRemoveStop: (Int) -> Unit,
    onSelectTravelMode: (TravelMode) -> Unit,
    onTogglePreviewOverview: () -> Unit,
    avoidTolls: Boolean,
    avoidMotorways: Boolean,
    onToggleAvoidTolls: () -> Unit,
    onToggleAvoidMotorways: () -> Unit,
    onCardHeight: (Int) -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        MapBackButton(
            onClick = onCancel,
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .windowInsetsPadding(horizontalInsets)
                .padding(start = 12.dp, top = 12.dp),
        )

        RoutePreviewCard(
            preview = preview,
            onStart = onStart,
            onRetry = onRetry,
            onCancel = onCancel,
            onSelectRouteOption = onSelectRouteOption,
            onAddStop = onAddStop,
            onRemoveStop = onRemoveStop,
            onSelectTravelMode = onSelectTravelMode,
            isOverviewMode = preview.isOverviewMode,
            onToggleOverview = onTogglePreviewOverview,
            avoidTolls = avoidTolls,
            avoidMotorways = avoidMotorways,
            onToggleAvoidTolls = onToggleAvoidTolls,
            onToggleAvoidMotorways = onToggleAvoidMotorways,
            modifier = Modifier
                .align(if (isLandscape) Alignment.BottomStart else Alignment.BottomCenter)
                .statusBarsPadding()
                .navigationBarsPadding()
                .windowInsetsPadding(horizontalInsets)
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .widthIn(max = if (isLandscape) 340.dp else 520.dp)
                .onSizeChanged { onCardHeight(it.height) },
        )
    }
}

@Composable
private fun NavigatingOverlay(
    state: DriveUiState,
    navigating: NavigationUiState.Navigating,
    mapController: MapController,
    actions: DriveActions,
    isLandscape: Boolean,
    horizontalInsets: WindowInsets,
) {
    val context = LocalContext.current
    val shareTrip: () -> Unit = {
        val dest = navigating.destination
        val lat = String.format(Locale.US, "%.5f", dest.location.lat)
        val lon = String.format(Locale.US, "%.5f", dest.location.lon)
        val text = L10n.f("Sto andando verso {0}. ", dest.title) +
            L10n.f("Arrivo previsto alle {0} ", formatArrivalClock(navigating.remainingDurationSeconds)) +
            "(${formatTravelTime(navigating.remainingDurationSeconds)}, " +
            "${formatDistance(navigating.remainingDistanceMeters)}). " +
            "https://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=17/$lat/$lon"
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        runCatching { context.startActivity(Intent.createChooser(send, L10n.t("Condividi viaggio"))) }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        if (isLandscape) {
            // LANDSCAPE DASHBOARD MODE:
            // Left column (<= 340 dp): Turn banner on top + ETA bar at the bottom. Alerts go beside
            // it, or under the banner on narrow phones; the upper part scrolls when it is too tall
            // so that nothing ends up under the ETA bar.
            val alertsBeside = LocalConfiguration.current.screenWidthDp >= LANDSCAPE_SIDE_ALERTS_MIN_WIDTH_DP
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxHeight()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .windowInsetsPadding(horizontalInsets)
                    .padding(start = 12.dp, top = 10.dp, bottom = 10.dp)
                    .widthIn(max = 340.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(bottom = 10.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    TurnByTurnBanner(navigating = navigating)
                    if (!alertsBeside) NavigationAlerts(navigating = navigating, gpsSignalLost = state.gpsSignalLost, actions = actions)
                }
                NavigationEtaBar(
                    remainingDistanceMeters = navigating.remainingDistanceMeters,
                    remainingDurationSeconds = navigating.remainingDurationSeconds,
                    arrivalEpochMillis = navigating.route.arrivalEpochMillis,
                    onExit = actions.onExitNavigation,
                    onShare = shareTrip,
                )
            }
            if (alertsBeside) {
                // Between the 340 dp left column and the right action buttons.
                Column(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .windowInsetsPadding(horizontalInsets)
                        .padding(start = 362.dp, end = 70.dp)
                        .widthIn(max = 340.dp),
                ) {
                    NavigationAlerts(navigating = navigating, gpsSignalLost = state.gpsSignalLost, actions = actions)
                }
            }

            // Right column: TTS + Overview + Search along route top-right.
            NavigationRightActions(
                voiceMode = state.voiceMode,
                isOverviewMode = navigating.isOverviewMode,
                onCycleVoice = actions.onCycleVoiceMode,
                onToggleOverview = actions.onToggleOverview,
                onAddStopDuringNavigation = actions.onOpenNavigationStopSearch
                    .takeIf { state.travelMode != TravelMode.TRANSIT },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .windowInsetsPadding(horizontalInsets)
                    .padding(end = 12.dp, top = 10.dp),
            )

            // Bottom-right (clear of right action column): Speedometer + Compass N + Recenter.
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .windowInsetsPadding(horizontalInsets)
                    .padding(end = 16.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Speedometer(
                    speedKmh = state.vehicle?.speedKmh ?: 0f,
                    speedLimitKmh = state.speedLimitKmh,
                )
                MapNorthBadge(controller = mapController, onClick = actions.onResetNorth)
                RecenterButton(
                    onClick = actions.onRecenter,
                    description = L10n.t("Ricentra la camera sul veicolo"),
                    following = state.isFollowingCamera && !navigating.isOverviewMode,
                    highlightBorder = !state.isFollowingCamera || navigating.isOverviewMode,
                )
            }
        } else {
            // PORTRAIT MODE:
            // The ETA bar grows with large fonts: the controls above it follow its measured height.
            var etaBarHeightPx by remember { mutableIntStateOf(0) }
            val aboveEtaBar = with(LocalDensity.current) { etaBarHeightPx.toDp() }
                .coerceAtLeast(NavigationEtaBarMinHeight) + 22.dp
            // Top: Turn banner (+ optional "Poi:" sub-banner) + Right action column underneath.
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .windowInsetsPadding(horizontalInsets)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                TurnByTurnBanner(navigating = navigating)
                Row(verticalAlignment = Alignment.Top) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        NavigationAlerts(navigating = navigating, gpsSignalLost = state.gpsSignalLost, actions = actions)
                    }
                    Column {
                        Spacer(modifier = Modifier.height(12.dp))
                        NavigationRightActions(
                            voiceMode = state.voiceMode,
                            isOverviewMode = navigating.isOverviewMode,
                            onCycleVoice = actions.onCycleVoiceMode,
                            onToggleOverview = actions.onToggleOverview,
                            onAddStopDuringNavigation = actions.onOpenNavigationStopSearch
                                .takeIf { state.travelMode != TravelMode.TRANSIT },
                        )
                    }
                }
            }

            // Bottom-left above ETA bar: Speedometer + upright Compass N.
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .navigationBarsPadding()
                    .windowInsetsPadding(horizontalInsets)
                    .padding(start = 16.dp, bottom = aboveEtaBar),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Speedometer(
                    speedKmh = state.vehicle?.speedKmh ?: 0f,
                    speedLimitKmh = state.speedLimitKmh,
                )
                MapNorthBadge(controller = mapController, onClick = actions.onResetNorth)
            }

            // Bottom-right above ETA bar: always-visible locate/recenter button (pink border when detached).
            RecenterButton(
                onClick = actions.onRecenter,
                description = L10n.t("Ricentra la camera sul veicolo"),
                following = state.isFollowingCamera && !navigating.isOverviewMode,
                highlightBorder = !state.isFollowingCamera || navigating.isOverviewMode,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .windowInsetsPadding(horizontalInsets)
                    .padding(end = 12.dp, bottom = aboveEtaBar),
            )

            // Bottom: ETA Bar (at least 68 dp tall, 10 dp margins above nav bar).
            NavigationEtaBar(
                remainingDistanceMeters = navigating.remainingDistanceMeters,
                remainingDurationSeconds = navigating.remainingDurationSeconds,
                arrivalEpochMillis = navigating.route.arrivalEpochMillis,
                onExit = actions.onExitNavigation,
                onShare = shareTrip,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .windowInsetsPadding(horizontalInsets)
                    .padding(horizontal = 10.dp, vertical = 10.dp)
                    .widthIn(max = 520.dp)
                    .onSizeChanged { etaBarHeightPx = it.height },
            )
        }
    }
}

/** Faster route offer, speed camera warning, parking suggestion and offline tag under the banner. */
@Composable
private fun NavigationAlerts(
    navigating: NavigationUiState.Navigating,
    gpsSignalLost: Boolean,
    actions: DriveActions,
) {
    if (gpsSignalLost) {
        Spacer(modifier = Modifier.height(10.dp))
        NoticeBanner(text = L10n.t("Segnale GPS perso: indicazioni in pausa"))
    }
    navigating.fasterRoute?.let { offer ->
        Spacer(modifier = Modifier.height(10.dp))
        FasterRouteCard(
            savingSeconds = offer.savingSeconds,
            newDurationSeconds = offer.route.totalDurationSeconds,
            onAccept = actions.onAcceptFasterRoute,
            onDismiss = actions.onDismissFasterRoute,
        )
    }
    navigating.speedCamera?.let { alert ->
        Spacer(modifier = Modifier.height(10.dp))
        SpeedCameraBadge(alert = alert)
    }
    if (navigating.showParkingSuggestion && navigating.fasterRoute == null) {
        Spacer(modifier = Modifier.height(10.dp))
        ParkingSuggestionChip(onClick = actions.onOpenParkingSearch)
    }
    if (navigating.route.isOffline) {
        Spacer(modifier = Modifier.height(10.dp))
        OfflineRouteTag()
    }
}

@Composable
private fun ArrivedOverlay(
    arrived: NavigationUiState.Arrived,
    speedKmh: Float,
    mapController: MapController,
    isLandscape: Boolean,
    horizontalInsets: WindowInsets,
    onResetNorth: () -> Unit,
    onFinish: () -> Unit,
    onCardHeight: (Int) -> Unit,
) {
    var cardHeightPx by remember { mutableIntStateOf(0) }
    val aboveCard = with(LocalDensity.current) { cardHeightPx.toDp() }.coerceAtLeast(84.dp) + 24.dp
    Box(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .align(if (isLandscape) Alignment.BottomEnd else Alignment.BottomStart)
                .navigationBarsPadding()
                .windowInsetsPadding(horizontalInsets)
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = if (isLandscape) 14.dp else aboveCard,
                ),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Speedometer(speedKmh = speedKmh)
            MapNorthBadge(controller = mapController, onClick = onResetNorth)
        }

        ArrivedCard(
            arrived = arrived,
            onFinish = onFinish,
            modifier = Modifier
                .align(if (isLandscape) Alignment.BottomStart else Alignment.BottomCenter)
                .navigationBarsPadding()
                .windowInsetsPadding(horizontalInsets)
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .widthIn(max = if (isLandscape) 340.dp else 520.dp)
                .onSizeChanged {
                    cardHeightPx = it.height
                    onCardHeight(it.height)
                },
        )
    }
}

/** Reads camera bearing locally so per-frame updates only recompose the compass badge. */
@Composable
private fun MapNorthBadge(
    controller: MapController,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bearing by controller.mapBearing.collectAsStateWithLifecycle()
    val offsetFromNorth = abs((((bearing + 180.0) % 360.0) + 360.0) % 360.0 - 180.0)
    if (offsetFromNorth <= 1.5) return
    NorthBadge(
        mapBearingDeg = bearing.toFloat(),
        onClick = onClick,
        modifier = modifier,
    )
}

private fun hasLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

private fun hasPreciseLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

/** False once the system has stopped showing the permission dialog (or after its first dismissal). */
private fun canAskLocationAgain(context: Context): Boolean =
    (context as? Activity)?.let { activity ->
        ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.ACCESS_FINE_LOCATION)
    } ?: true

private fun openAppSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            ),
        )
    }
}

/** Vehicle position, or the map centre while it is unknown. */
private fun currentCenter(state: DriveUiState, mapController: MapController): GeoPoint =
    state.vehicle?.let { GeoPoint(it.lat, it.lon) }
        ?: mapController.camera.value.let { GeoPoint(it.lat, it.lon) }

/** Landscape width that leaves room for the alerts between the left column and the right buttons. */
private const val LANDSCAPE_SIDE_ALERTS_MIN_WIDTH_DP = 720
private const val NAV_POI_LABEL_MIN_ZOOM = 15.5f
private const val DEFAULT_POI_LABEL_MIN_ZOOM = 16.8f

private fun isLocationEnabled(context: Context): Boolean {
    val manager = context.getSystemService(android.location.LocationManager::class.java) ?: return true
    return androidx.core.location.LocationManagerCompat.isLocationEnabled(manager)
}

/**
 * When location is turned off, shows the Google Play services "turn on location" dialog through
 * [onResolution]; without Play services opens the system location settings instead.
 */
private fun requestLocationServices(context: Context, onResolution: (IntentSenderRequest) -> Unit) {
    if (isLocationEnabled(context)) return
    val request = com.google.android.gms.location.LocationSettingsRequest.Builder()
        .addLocationRequest(
            com.google.android.gms.location.LocationRequest.Builder(
                com.google.android.gms.location.Priority.PRIORITY_HIGH_ACCURACY,
                1_000L,
            ).build(),
        )
        .setAlwaysShow(true)
        .build()
    val openSettings = {
        runCatching {
            context.startActivity(
                Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        Unit
    }
    runCatching {
        com.google.android.gms.location.LocationServices.getSettingsClient(context)
            .checkLocationSettings(request)
            .addOnFailureListener { error ->
                if (error is com.google.android.gms.common.api.ResolvableApiException) {
                    onResolution(IntentSenderRequest.Builder(error.resolution).build())
                } else {
                    openSettings()
                }
            }
    }.onFailure { openSettings() }
}
