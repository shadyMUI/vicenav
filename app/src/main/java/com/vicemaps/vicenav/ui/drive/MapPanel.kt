package com.vicemaps.vicenav.ui.drive

import com.vicemaps.vicenav.i18n.L10n
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.net.ConnectivityManager
import android.net.Network
import android.view.Gravity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vicemaps.vicenav.config.MapLayerMode
import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.map.CameraPose
import com.vicemaps.vicenav.map.CameraSwitchAnimator
import com.vicemaps.vicenav.map.CameraSwitchKind
import com.vicemaps.vicenav.map.MapCameraState
import com.vicemaps.vicenav.map.MapController
import com.vicemaps.vicenav.map.OffScreenIndicator
import com.vicemaps.vicenav.map.MapScale
import com.vicemaps.vicenav.map.MarkerState
import com.vicemaps.vicenav.map.PoiCatalog
import com.vicemaps.vicenav.map.PoiCategory
import com.vicemaps.vicenav.map.PoiIconFactory
import com.vicemaps.vicenav.map.PoiSelection
import com.vicemaps.vicenav.map.RouteGeometry
import com.vicemaps.vicenav.map.ScaleBarInfo
import com.vicemaps.vicenav.offline.OfflineMapServer
import com.vicemaps.vicenav.search.MvtPoiDecoder
import com.vicemaps.vicenav.search.PlaceSuggestion
import com.vicemaps.vicenav.themes.LoadedTheme
import com.vicemaps.vicenav.themes.ThemeRepository
import com.vicemaps.vicenav.ui.components.OutlinedHudText
import com.vicemaps.vicenav.ui.theme.ViceSans
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.gestures.RotateGestureDetector
import org.maplibre.android.gestures.ShoveGestureDetector
import org.maplibre.android.gestures.StandardScaleGestureDetector
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.abs
import kotlin.math.min

private const val PLAYER_SOURCE_ID = "vicenav-player-source"
private const val PLAYER_ACCURACY_LAYER_ID = "vicenav-player-accuracy"
private const val PLAYER_CONE_LAYER_ID = "vicenav-player-cone"
private const val PLAYER_CONE_IMAGE_ID = "vicenav-player-cone-icon"
private const val PLAYER_LAYER_ID = "vicenav-player-layer"
private const val PLAYER_IMAGE_ID = "vicenav-player-icon"

private const val SOURCE_SATELLITE = "vicenav-satellite-source"
private const val LAYER_SATELLITE = "vicenav-satellite-layer"
private const val SOURCE_BIKE = "vicenav-bike-source"
private const val LAYER_BIKE = "vicenav-bike-layer"
private const val SOURCE_TRANSIT = "vicenav-transit-source"
private const val LAYER_TRANSIT = "vicenav-transit-layer"
private const val BUILDING_3D_LAYER_ID = "building_3d"
private const val ROAD_LABEL_ANCHOR_LAYER_ID = "road_label_minor"

private const val SATELLITE_TILE_URL = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
private const val BIKE_TILE_URL = "https://a.tile-cyclosm.openstreetmap.fr/cyclosm/{z}/{x}/{y}.png"
private const val TRANSIT_TILE_URL = "https://a.tiles.openrailwaymap.org/standard/{z}/{x}/{y}.png"
private const val ROUTE_ALT_TAP_TOLERANCE_DP = 22f

private const val OSM_ATTRIBUTION = "<a href=\"https://www.openstreetmap.org/copyright\">© OpenStreetMap</a>"
private const val SATELLITE_ATTRIBUTION = "<a href=\"https://www.esri.com\">© Esri, Maxar, Earthstar Geographics</a>"
private const val BIKE_ATTRIBUTION = "<a href=\"https://www.cyclosm.org\">© CyclOSM</a> $OSM_ATTRIBUTION"
private const val TRANSIT_ATTRIBUTION = "<a href=\"https://www.openrailwaymap.org\">© OpenRailwayMap</a> $OSM_ATTRIBUTION"

private const val ROUTE_SOURCE_ID = "vicenav-route-source"
private const val ROUTE_CASING_LAYER_ID = "vicenav-route-casing"
private const val ROUTE_LAYER_ID = "vicenav-route-line"
private const val ROUTE_ALT_SOURCE_ID = "vicenav-route-alt-source"
private const val ROUTE_ALT_LAYER_ID = "vicenav-route-alt-line"
private const val ROUTE_ALT_COLOR = "#6E7888"

private const val ROUTE_ORIGIN_SOURCE_ID = "vicenav-origin-source"
private const val ROUTE_ORIGIN_LAYER_ID = "vicenav-origin-layer"
private const val ROUTE_DEST_SOURCE_ID = "vicenav-dest-source"
private const val ROUTE_DEST_LAYER_ID = "vicenav-dest-layer"

/** Vector source id used by the bundled OpenFreeMap styles (OpenMapTiles schema). */
private const val OPENMAPTILES_SOURCE_ID = "openmaptiles"
private const val POI_SOURCE_LAYER = "poi"
private const val POI_ICON_LAYER_ID = "vicenav-poi-icons"
private const val POI_SELECTED_LAYER_ID = "vicenav-poi-selected"
private const val POI_SELECTED_SOURCE_ID = "vicenav-poi-selected-source"
private const val SEARCH_PIN_SOURCE_ID = "vicenav-search-pin-source"
private const val SPEED_CAMERA_SOURCE_ID = "vicenav-speed-camera-source"
private const val SPEED_CAMERA_LAYER_ID = "vicenav-speed-camera-layer"
private const val SPEED_CAMERA_IMAGE_ID = "vicenav-speed-camera-icon"
private const val SEARCH_PIN_LAYER_ID = "vicenav-search-pin-layer"
private const val SEARCH_PIN_IMAGE_ID = "vicenav-search-pin-icon"
private const val SEARCH_PIN_TAP_TOLERANCE_DP = 22f
private const val SEARCH_FRAME_WITH_USER_MAX_METERS = 3_000.0
private const val POI_MIN_ZOOM = 14.8f
private const val POI_LABEL_MIN_ZOOM = 16.8f
private const val POI_TAP_TOLERANCE_DP = 16f
private const val POI_FOCUS_ANIM_MILLIS = 620
/** The card grows in several steps while photos and reviews load: wait for it to settle. */
private const val POI_REFOCUS_DELAY_MILLIS = 400L
private val POI_FOCUS_MIN_VISIBLE = 72.dp
private val ATTRIBUTION_MARGIN = 8.dp
/** Lets a new connection settle before the style is loaded again. */
private const val RECONNECT_DELAY_MILLIS = 1_500L

private const val ROUTE_PINK = 0xFFFF4D9E.toInt()
private const val ROUTE_EDGE = 0xFFFFE0F0.toInt()
private const val DARK_STROKE = 0xFF0B0C0E.toInt()

private const val ROUTE_TAIL_METERS = 40.0
private const val ROUTE_AHEAD_METERS = 900.0
private const val ROUTE_UPDATE_INTERVAL_NANOS = 50_000_000L
private const val CAMERA_ANIM_MILLIS = 700
private const val NORTH_ANIM_MILLIS = 380
private const val SNAP_TO_VEHICLE_METERS = 2.0

/** Free space between the vehicle cursor center and the card below it. */
private val VEHICLE_CLEARANCE = 52.dp

/**
 * One-shot requests already handled. Starts from the values found at the first composition, so a
 * recreated screen (rotation) does not replay the last animation. Kept by the caller when the map
 * can leave the screen, so a request made meanwhile is still played when it comes back.
 */
class HandledRequests(
    var cameraSwitch: Int,
    var northReset: Int,
    var overview: Int,
    var poiFocus: Int,
    var searchFrame: Int,
)

/**
 * Hosts the MapLibre [MapView] inside Compose with full lifecycle safety, gesture handling,
 * long-press pin selection, active Turn-by-Turn pink route + faded tail, on-map origin/destination
 * markers, and a safe-area clamped pink edge dot shown ONLY when a destination is set and falls
 * outside the visible safe viewport.
 */
@Composable
fun MapPanel(
    theme: LoadedTheme?,
    controller: MapController,
    routeOverlay: RouteOverlay?,
    northResetSeq: Int,
    overviewSeq: Int,
    cameraSwitch: CameraSwitchRequest? = null,
    poiIconsEnabled: Boolean,
    poiLabelsEnabled: Boolean,
    /** Zoom from which POI names are drawn; lower while driving so names stay under the icons. */
    poiLabelMinZoom: Float = POI_LABEL_MIN_ZOOM,
    poiClickEnabled: Boolean,
    selectedPoi: PoiSelection?,
    poiFocusSeq: Int,
    onPoiSelected: (PoiSelection) -> Unit,
    onPoiCleared: () -> Unit,
    attributionTint: Int,
    onUserGesture: () -> Unit,
    onMapLongPress: (GeoPoint) -> Unit,
    modifier: Modifier = Modifier,
    mapLayerMode: MapLayerMode = MapLayerMode.DEFAULT,
    onSelectRouteOption: (Int) -> Unit = {},
    vehicleAccuracyMeters: Float? = null,
    showHeadingCone: Boolean = false,
    showScaleBar: Boolean = false,
    searchPins: List<PlaceSuggestion> = emptyList(),
    searchResultsFrameSeq: Int = 0,
    onSearchPinSelected: (PlaceSuggestion) -> Unit = {},
    /** Buildings at their real height (true) or as low blocks (false). */
    buildings3d: Boolean = true,
    /** Speed cameras along the active route. */
    speedCameras: List<GeoPoint> = emptyList(),
    safeTop: Dp = 128.dp,
    safeBottom: Dp = 100.dp,
    safeLeft: Dp = 20.dp,
    safeRight: Dp = 20.dp,
    /** Distance from the bottom edge to the top of the place card, if [safeBottom] leaves it out. */
    poiCardInset: Dp = 0.dp,
    /** Called with the seq of a camera switch once it has been played (or skipped as stale). */
    onCameraSwitchFinished: (Int) -> Unit = {},
    /** Where the attribution button sits: a bottom margin that no overlay covers. */
    attributionGravity: Int = Gravity.BOTTOM or Gravity.END,
    /** Bottom margin of the attribution button; `null` keeps it just above the system bar. */
    attributionBottom: Dp? = null,
    /** Zoom applied when it changes, keeping the center (offline area preview). */
    fitZoom: Double? = null,
    tiltEnabled: Boolean = true,
    /** Live camera center and zoom, also during gestures and animations. */
    onCameraMove: (center: GeoPoint, zoom: Double) -> Unit = { _, _ -> },
    handled: HandledRequests = remember {
        HandledRequests(
            cameraSwitch = cameraSwitch?.seq ?: 0,
            northReset = northResetSeq,
            overview = overviewSeq,
            poiFocus = poiFocusSeq,
            searchFrame = searchResultsFrameSeq,
        )
    },
    /** The whole route is being shown: frame it again if the screen is recreated. */
    routeOverviewActive: Boolean = false,
    /** The route preview card is open: keep what it frames in view while the card changes height. */
    previewActive: Boolean = false,
    /** Height covered at the bottom while following: the vehicle stays above it. */
    vehicleBottomInset: Dp = 0.dp,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    val currentOnUserGesture by rememberUpdatedState(onUserGesture)
    val currentOnMapLongPress by rememberUpdatedState(onMapLongPress)
    val currentOnSelectRouteOption by rememberUpdatedState(onSelectRouteOption)
    val currentVehicleAccuracy by rememberUpdatedState(vehicleAccuracyMeters)
    val currentShowHeadingCone by rememberUpdatedState(showHeadingCone)
    val currentMapLayerMode by rememberUpdatedState(mapLayerMode)
    val currentSearchPins by rememberUpdatedState(searchPins)
    val currentOnSearchPinSelected by rememberUpdatedState(onSearchPinSelected)
    val isNightTheme = theme?.config?.id == ThemeRepository.NIGHT_THEME_ID
    val currentIsNightTheme by rememberUpdatedState(isNightTheme)
    val currentSafeTop by rememberUpdatedState(safeTop)
    val currentSafeBottom by rememberUpdatedState(safeBottom)
    val currentSafeLeft by rememberUpdatedState(safeLeft)
    val currentSafeRight by rememberUpdatedState(safeRight)
    val currentOverlay by rememberUpdatedState(routeOverlay)
    val currentOnPoiSelected by rememberUpdatedState(onPoiSelected)
    val currentOnPoiCleared by rememberUpdatedState(onPoiCleared)
    val currentPoiClickEnabled by rememberUpdatedState(poiClickEnabled)
    val currentPoiIconsEnabled by rememberUpdatedState(poiIconsEnabled)
    val currentPoiLabelsEnabled by rememberUpdatedState(poiLabelsEnabled)
    val currentSelectedPoi by rememberUpdatedState(selectedPoi)
    val currentPoiCardInset by rememberUpdatedState(poiCardInset)
    val currentOnCameraSwitchFinished by rememberUpdatedState(onCameraSwitchFinished)
    val currentOnCameraMove by rememberUpdatedState(onCameraMove)
    val currentRouteOverviewActive by rememberUpdatedState(routeOverviewActive)
    val currentCameraSwitch by rememberUpdatedState(cameraSwitch)
    val currentVehicleInset by rememberUpdatedState(vehicleBottomInset)
    // Destination view shown last by a camera switch and the gestures counted then.
    var landingPose by remember { mutableStateOf<CameraPose?>(null) }
    var landingGestures by remember { mutableIntStateOf(0) }

    // Padding that centers the destination in the area left free by the preview card.
    fun landingPadding(): DoubleArray = with(density) {
        val vertical = verticalPadding(-(currentSafeBottom - currentSafeTop).toPx().toDouble())
        doubleArrayOf((currentSafeLeft - currentSafeRight).toPx().toDouble().coerceAtLeast(0.0), vertical[1], 0.0, vertical[3])
    }
    fun vehiclePadding(view: MapView): Double =
        topPadding(view, controller, with(density) { currentVehicleInset.toPx() + VEHICLE_CLEARANCE.toPx() * (if (currentVehicleInset > 0.dp) 1 else 0) })
    val mapView = remember {
        MapView(context).apply { onCreate(null) }
    }

    // Forward every host lifecycle event to the MapView and destroy it exactly once.
    DisposableEffect(lifecycleOwner, mapView) {
        var destroyed = false
        val observer = LifecycleEventObserver { _, event ->
            if (destroyed) return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> {
                    mapView.onDestroy()
                    destroyed = true
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        when {
            lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) -> {
                mapView.onStart()
                mapView.onResume()
            }
            lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) -> {
                mapView.onStart()
            }
            else -> Unit
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (!destroyed) {
                // MapLibre releases its network receiver and file source only in onStop().
                val state = lifecycleOwner.lifecycle.currentState
                if (state.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
                if (state.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
                mapView.onDestroy()
                destroyed = true
            }
        }
    }

    var mapInstance by remember { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyle by remember { mutableStateOf<Style?>(null) }
    var scaleBarInfo by remember { mutableStateOf<ScaleBarInfo?>(null) }
    var viewportHeight by remember { mutableIntStateOf(0) }
    // Map gestures so far; the POI focus stops adjusting itself after one.
    var gestureCount by remember { mutableIntStateOf(0) }
    var styleReloadSeq by remember { mutableIntStateOf(0) }
    // Clamped edge dot offset (px); non-null ONLY when destination is set and off-screen.
    var offScreenWaypointOffset by remember { mutableStateOf<Offset?>(null) }
    val showOffScreenWaypoint by remember { derivedStateOf { offScreenWaypointOffset != null } }

    // Back online after tiles or glyphs could not be served: load the style again.
    DisposableEffect(mapView) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        var disposed = false
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                mapView.postDelayed(
                    { if (!disposed && OfflineMapServer.consumeOutage()) styleReloadSeq++ },
                    RECONNECT_DELAY_MILLIS,
                )
            }
        }
        val registered = manager != null && runCatching { manager.registerDefaultNetworkCallback(callback) }.isSuccess
        onDispose {
            disposed = true
            if (registered) runCatching { manager?.unregisterNetworkCallback(callback) }
        }
    }

    LaunchedEffect(mapView) {
        val onGesture = {
            gestureCount++
            currentOnUserGesture()
        }
        mapView.getMapAsync { map ->
            map.uiSettings.apply {
                setCompassEnabled(false)
                setLogoEnabled(false)
                setAttributionEnabled(true)
                setAttributionTintColor(attributionTint)
                setRotateGesturesEnabled(true)
                setTiltGesturesEnabled(tiltEnabled)
                setZoomGesturesEnabled(true)
                setScrollGesturesEnabled(true)
                setDoubleTapGesturesEnabled(true)
            }
            map.addOnMoveListener(object : MapLibreMap.OnMoveListener {
                override fun onMoveBegin(detector: MoveGestureDetector) = onGesture()
                override fun onMove(detector: MoveGestureDetector) = Unit
                override fun onMoveEnd(detector: MoveGestureDetector) = Unit
            })
            map.addOnRotateListener(object : MapLibreMap.OnRotateListener {
                override fun onRotateBegin(detector: RotateGestureDetector) = onGesture()
                override fun onRotate(detector: RotateGestureDetector) = Unit
                override fun onRotateEnd(detector: RotateGestureDetector) = Unit
            })
            map.addOnScaleListener(object : MapLibreMap.OnScaleListener {
                override fun onScaleBegin(detector: StandardScaleGestureDetector) = onGesture()
                override fun onScale(detector: StandardScaleGestureDetector) = Unit
                override fun onScaleEnd(detector: StandardScaleGestureDetector) = Unit
            })
            map.addOnShoveListener(object : MapLibreMap.OnShoveListener {
                override fun onShoveBegin(detector: ShoveGestureDetector) = onGesture()
                override fun onShove(detector: ShoveGestureDetector) = Unit
                override fun onShoveEnd(detector: ShoveGestureDetector) = Unit
            })
            map.addOnMapClickListener { latLng ->
                val screen = map.projection.toScreenLocation(latLng)
                if (screen.x.isNaN() || screen.y.isNaN()) return@addOnMapClickListener false
                val overlay = currentOverlay
                if (overlay?.mode == RouteOverlayMode.PREVIEW && overlay.alternatives.isNotEmpty()) {
                    val altTolerance = ROUTE_ALT_TAP_TOLERANCE_DP * context.resources.displayMetrics.density
                    val altRect = RectF(
                        screen.x - altTolerance,
                        screen.y - altTolerance,
                        screen.x + altTolerance,
                        screen.y + altTolerance,
                    )
                    val altFeature = map.queryRenderedFeatures(altRect, ROUTE_ALT_LAYER_ID).firstOrNull()
                    val altIndex = altFeature?.getNumberProperty("routeIndex")?.toInt()
                    if (altIndex != null) {
                        currentOnSelectRouteOption(altIndex)
                        return@addOnMapClickListener true
                    }
                }
                val pins = currentSearchPins
                if (pins.isNotEmpty()) {
                    val pinTolerance = SEARCH_PIN_TAP_TOLERANCE_DP * context.resources.displayMetrics.density
                    val pinRect = RectF(
                        screen.x - pinTolerance,
                        screen.y - pinTolerance,
                        screen.x + pinTolerance,
                        screen.y + pinTolerance,
                    )
                    val pinFeature = map.queryRenderedFeatures(pinRect, SEARCH_PIN_LAYER_ID).firstOrNull()
                    val pinIndex = pinFeature?.getNumberProperty("pinIndex")?.toInt()
                    if (pinIndex != null && pinIndex in pins.indices) {
                        currentOnSearchPinSelected(pins[pinIndex])
                        return@addOnMapClickListener true
                    }
                }
                if (!currentPoiClickEnabled || !currentPoiIconsEnabled) {
                    return@addOnMapClickListener false
                }
                val tolerance = POI_TAP_TOLERANCE_DP * context.resources.displayMetrics.density
                val rect = RectF(
                    screen.x - tolerance,
                    screen.y - tolerance,
                    screen.x + tolerance,
                    screen.y + tolerance,
                )
                val feature = map.queryRenderedFeatures(rect, POI_ICON_LAYER_ID).firstOrNull()
                val point = feature?.geometry() as? Point
                if (feature != null && point != null) {
                    val match = PoiCatalog.resolve(
                        subclass = feature.getStringProperty("subclass"),
                        className = feature.getStringProperty("class"),
                    )
                    if (match != null) {
                        currentOnPoiSelected(
                            PoiSelection(
                                name = PoiCatalog.displayName(feature.getStringProperty("name"), match),
                                categoryLabel = L10n.t(match.category.label),
                                iconId = match.category.iconId,
                                location = GeoPoint(point.latitude(), point.longitude()),
                                osmRef = feature.id()?.toLongOrNull()?.let(MvtPoiDecoder::osmRefFor),
                            ),
                        )
                        return@addOnMapClickListener true
                    }
                }
                currentOnPoiCleared()
                false
            }
            map.addOnMapLongClickListener { latLng ->
                currentOnMapLongPress(GeoPoint(latLng.latitude, latLng.longitude))
                true
            }
            map.addOnCameraMoveListener {
                val pos = map.cameraPosition
                controller.onMapBearingChanged(pos.bearing.toDouble())
                pos.target?.let { target ->
                    val nextScale = MapScale.scaleBarFor(target.latitude, pos.zoom)
                    if (nextScale != scaleBarInfo) scaleBarInfo = nextScale
                    currentOnCameraMove(GeoPoint(target.latitude, target.longitude), pos.zoom)
                }
            }
            map.addOnCameraIdleListener {
                val position = map.cameraPosition
                position.target?.let { target ->
                    val nextScale = MapScale.scaleBarFor(target.latitude, position.zoom)
                    if (nextScale != scaleBarInfo) scaleBarInfo = nextScale
                    if (!controller.isFollowing.value) {
                        controller.syncCamera(
                            lat = target.latitude,
                            lon = target.longitude,
                            zoom = position.zoom,
                            bearingDeg = position.bearing,
                            pitchDeg = position.tilt,
                        )
                    }
                }
            }
            map.moveCamera(
                CameraUpdateFactory.newCameraPosition(
                    // The low anchor is for the vehicle; a place or a map moved by hand stays centered.
                    controller.camera.value.toCameraPosition(
                        if (controller.isFollowing.value) vehiclePadding(mapView) else 0.0,
                    ),
                ),
            )
            mapInstance = map
        }
    }

    // Keep the attribution button reachable: above the system bar or the overlay of the caller.
    val layoutDirection = LocalLayoutDirection.current
    val systemBars = WindowInsets.navigationBars.asPaddingValues()
    val attributionBottomMargin = attributionBottom ?: (systemBars.calculateBottomPadding() + ATTRIBUTION_MARGIN)
    val attributionStartMargin = systemBars.calculateStartPadding(layoutDirection) + ATTRIBUTION_MARGIN
    val attributionEndMargin = systemBars.calculateEndPadding(layoutDirection) + ATTRIBUTION_MARGIN
    LaunchedEffect(
        mapInstance,
        attributionGravity,
        attributionBottomMargin,
        attributionStartMargin,
        attributionEndMargin,
    ) {
        val map = mapInstance ?: return@LaunchedEffect
        with(density) {
            map.uiSettings.setAttributionGravity(attributionGravity)
            map.uiSettings.setAttributionMargins(
                attributionStartMargin.roundToPx(),
                0,
                attributionEndMargin.roundToPx(),
                attributionBottomMargin.roundToPx(),
            )
        }
    }

    // Fit the requested zoom around the current center; the first time there is nothing to animate.
    var fitZoomApplied by remember { mutableStateOf(false) }
    LaunchedEffect(mapInstance, fitZoom, viewportHeight) {
        val map = mapInstance ?: return@LaunchedEffect
        val zoom = fitZoom ?: return@LaunchedEffect
        if (viewportHeight <= 0) return@LaunchedEffect
        val update = CameraUpdateFactory.newCameraPosition(
            CameraPosition.Builder(map.cameraPosition)
                .zoom(zoom)
                .padding(verticalPadding(mapView, controller))
                .build(),
        )
        if (fitZoomApplied) {
            map.animateCamera(update, NORTH_ANIM_MILLIS)
        } else {
            map.moveCamera(update)
            fitZoomApplied = true
        }
    }

    // Apply Day / Night style JSON and reinstall overlay layers.
    val styleJson = theme?.styleJson
    LaunchedEffect(mapInstance, styleJson, styleReloadSeq) {
        val map = mapInstance ?: return@LaunchedEffect
        val json = styleJson ?: return@LaunchedEffect
        loadedStyle = null
        val isNight = theme?.config?.id == ThemeRepository.NIGHT_THEME_ID
        val iconDensity = density.density
        // Starting the loopback server and rewriting the style stay off the main thread.
        val localJson = withContext(Dispatchers.IO) { OfflineMapServer.rewriteStyle(context, json) }
        map.setStyle(Style.Builder().fromJson(localJson)) { style ->
            // POI layers sit above buildings and street labels; route and cursor go on top of them.
            installPoiLayers(
                style = style,
                isNight = isNight,
                iconDensity = iconDensity,
                iconsVisible = currentPoiIconsEnabled,
                labelsVisible = currentPoiLabelsEnabled && currentPoiIconsEnabled,
                selectedVisible = currentSelectedPoi != null && currentPoiIconsEnabled,
            )
            installRouteLayers(style)
            installMarkerLayers(style)
            installSearchPinLayer(style, context)
            installSpeedCameraLayer(style, context)
            installPlayerLayer(style, context)
            installOverlayMapLayers(style)
            applyMapLayerMode(style, currentMapLayerMode, currentIsNightTheme)
            loadedStyle = style
        }
    }

    // Toggle Satellite / Bike / Transit raster overlay layers, 3D buildings and label contrast.
    LaunchedEffect(loadedStyle, mapLayerMode, isNightTheme, buildings3d) {
        val style = loadedStyle ?: return@LaunchedEffect
        applyMapLayerMode(style, mapLayerMode, isNightTheme)
        applyBuildingHeights(style, buildings3d, isNightTheme)
    }

    // Speed cameras of the active route as small square map markers.
    LaunchedEffect(loadedStyle, speedCameras) {
        val style = loadedStyle ?: return@LaunchedEffect
        style.getSourceAs<GeoJsonSource>(SPEED_CAMERA_SOURCE_ID)?.setGeoJson(
            FeatureCollection.fromFeatures(
                speedCameras.map { Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)) },
            ),
        )
    }

    // POI visibility: icons follow the persisted setting (hidden while search result pins are shown).
    val hasSearchPins = searchPins.isNotEmpty()
    LaunchedEffect(loadedStyle, poiIconsEnabled, poiLabelsEnabled, poiLabelMinZoom, selectedPoi, hasSearchPins) {
        val style = loadedStyle ?: return@LaunchedEffect
        style.getLayer(POI_ICON_LAYER_ID)?.setProperties(
            PropertyFactory.visibility(if (poiIconsEnabled && !hasSearchPins) Property.VISIBLE else Property.NONE),
            PropertyFactory.textField(
                if (poiIconsEnabled && poiLabelsEnabled && !hasSearchPins) {
                    poiLabelExpression(poiLabelMinZoom)
                } else {
                    Expression.literal("")
                },
            ),
        )
        style.getLayer(POI_SELECTED_LAYER_ID)?.setProperties(
            PropertyFactory.visibility(
                if ((poiIconsEnabled || hasSearchPins) && selectedPoi != null) Property.VISIBLE else Property.NONE,
            ),
        )
    }

    // Populate search result pins on the map like Google Maps.
    LaunchedEffect(loadedStyle, searchPins) {
        val style = loadedStyle ?: return@LaunchedEffect
        val source = style.getSourceAs<GeoJsonSource>(SEARCH_PIN_SOURCE_ID) ?: return@LaunchedEffect
        source.setGeoJson(
            FeatureCollection.fromFeatures(
                searchPins.mapIndexed { index, place ->
                    Feature.fromGeometry(Point.fromLngLat(place.location.lon, place.location.lat)).apply {
                        addNumberProperty("pinIndex", index)
                        addStringProperty("title", place.title)
                    }
                },
            ),
        )
    }

    // Frame the nearest search pins + vehicle position when entering map-results mode.
    LaunchedEffect(mapInstance, searchResultsFrameSeq) {
        val map = mapInstance ?: return@LaunchedEffect
        if (searchResultsFrameSeq <= handled.searchFrame) return@LaunchedEffect
        handled.searchFrame = searchResultsFrameSeq
        val pins = currentSearchPins
        if (pins.isEmpty()) return@LaunchedEffect
        currentOnUserGesture()
        val points = pins.take(10).map { it.location }
        val leftPx = with(density) { (currentSafeLeft + 24.dp).roundToPx() }
        val topPx = with(density) { (currentSafeTop + 16.dp).roundToPx() }
        val rightPx = with(density) { (currentSafeRight + 24.dp).roundToPx() }
        val bottomPx = with(density) { (currentSafeBottom + 24.dp).roundToPx() }
        // Keep the user in view only when the results are around them, not for "Cerca in questa zona".
        val marker = controller.marker.value?.takeIf { m ->
            GeoPoint(m.lat, m.lon).distanceTo(points.first()) <= SEARCH_FRAME_WITH_USER_MAX_METERS
        }
        if (points.size >= 2 || marker != null) {
            frameRouteBounds(
                map = map,
                points = points,
                marker = marker,
                leftPx = leftPx,
                topPx = topPx,
                rightPx = rightPx,
                bottomPx = bottomPx,
            )
        } else {
            val single = points.first()
            map.animateCamera(
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(LatLng(single.lat, single.lon))
                        .zoom(16.0)
                        .bearing(0.0)
                        .tilt(0.0)
                        .build(),
                ),
                CAMERA_ANIM_MILLIS,
            )
        }
        delay(CAMERA_ANIM_MILLIS.toLong())
        syncControllerFromMap(map, controller)
    }

    // Pink selection ring under the tapped POI.
    LaunchedEffect(loadedStyle, selectedPoi) {
        val style = loadedStyle ?: return@LaunchedEffect
        val source = style.getSourceAs<GeoJsonSource>(POI_SELECTED_SOURCE_ID) ?: return@LaunchedEffect
        val poi = selectedPoi
        source.setGeoJson(
            if (poi != null) {
                FeatureCollection.fromFeature(
                    Feature.fromGeometry(Point.fromLngLat(poi.location.lon, poi.location.lat)),
                )
            } else {
                FeatureCollection.fromFeatures(emptyList<Feature>())
            },
        )
    }

    // Tapped POI: pause follow mode and glide the camera so the POI stays clear of the bottom card.
    // The card grows while details load: follow it until the user moves the map.
    LaunchedEffect(mapInstance, poiFocusSeq) {
        val map = mapInstance ?: return@LaunchedEffect
        val isNew = poiFocusSeq > handled.poiFocus
        handled.poiFocus = poiFocusSeq
        val poi = currentSelectedPoi ?: return@LaunchedEffect
        // Recreated screen: same place, but the free area has changed.
        if (!isNew && controller.isFollowing.value) return@LaunchedEffect
        snapshotFlow { viewportHeight }.first { it > 0 }
        if (isNew) currentOnUserGesture()
        val gesturesAtFocus = gestureCount
        var focusedBottom = currentSafeBottom + 72.dp
        fun focusAbove(bottom: Dp, zoom: Double) {
            val (topPx, bottomPx) = with(density) {
                poiFocusPadding(
                    heightPx = mapView.height,
                    topPx = (currentSafeTop + 16.dp).roundToPx(),
                    bottomPx = bottom.roundToPx(),
                    minVisiblePx = POI_FOCUS_MIN_VISIBLE.roundToPx(),
                )
            }
            val position = CameraPosition.Builder()
                .target(LatLng(poi.location.lat, poi.location.lon))
                .zoom(zoom)
                .bearing(0.0)
                .tilt(0.0)
                .padding(0.0, topPx.toDouble(), 0.0, bottomPx.toDouble())
                .build()
            val update = CameraUpdateFactory.newCameraPosition(position)
            if (isNew) map.animateCamera(update, POI_FOCUS_ANIM_MILLIS) else map.moveCamera(update)
        }
        val zoom = maxOf(map.cameraPosition.zoom, 17.0)
        focusAbove(focusedBottom, zoom)
        snapshotFlow { maxOf(currentPoiCardInset, currentSafeBottom + 72.dp) }.collectLatest { inset ->
            delay(POI_REFOCUS_DELAY_MILLIS)
            val samePoi = currentSelectedPoi?.location == poi.location
            if (samePoi && gestureCount == gesturesAtFocus && !controller.isFollowing.value && inset > focusedBottom) {
                focusedBottom = inset
                focusAbove(inset, zoom)
            }
        }
    }

    // Compass tap: smoothly rotate map bearing back to North (0°) and flatten tilt (0°).
    LaunchedEffect(mapInstance, northResetSeq) {
        val map = mapInstance ?: return@LaunchedEffect
        if (northResetSeq <= handled.northReset) return@LaunchedEffect
        handled.northReset = northResetSeq
        val flatNorth = CameraPosition.Builder(map.cameraPosition)
            .bearing(0.0)
            .tilt(0.0)
            .build()
        map.animateCamera(CameraUpdateFactory.newCameraPosition(flatNorth), NORTH_ANIM_MILLIS)
    }

    // Overview button in Navigating: flat north-up view of the remaining route.
    LaunchedEffect(mapInstance, overviewSeq) {
        val map = mapInstance ?: return@LaunchedEffect
        val isNew = overviewSeq > handled.overview
        handled.overview = overviewSeq
        if (!isNew) {
            if (!currentRouteOverviewActive || cameraSwitch != null) return@LaunchedEffect
            snapshotFlow { viewportHeight }.first { it > 0 }
        }
        val overlay = currentOverlay ?: return@LaunchedEffect
        if (overlay.points.size < 2) return@LaunchedEffect
        frameRouteBounds(
            map = map,
            points = overlay.points,
            marker = controller.marker.value,
            leftPx = with(density) { (currentSafeLeft + 28.dp).roundToPx() },
            topPx = with(density) { (currentSafeTop + 20.dp).roundToPx() },
            rightPx = with(density) { (currentSafeRight + 28.dp).roundToPx() },
            bottomPx = with(density) { (currentSafeBottom + 20.dp).roundToPx() },
            animate = isNew,
        )
    }

    // Camera switch requests from DriveViewModel: search flight, ease, route overview and the
    // compact return to the vehicle driving view. A new seq cancels the running animation.
    LaunchedEffect(mapInstance, cameraSwitch?.seq) {
        val map = mapInstance ?: return@LaunchedEffect
        val request = cameraSwitch ?: return@LaunchedEffect
        val plan = request.plan
        if (request.seq <= handled.cameraSwitch) {
            // Already played before the screen was recreated. A return cut short by the
            // recreation must still end up following the vehicle.
            if (plan.kind == CameraSwitchKind.RETURN) controller.recenter()
            currentOnCameraSwitchFinished(request.seq)
            return@LaunchedEffect
        }
        handled.cameraSwitch = request.seq
        when (plan.kind) {
            CameraSwitchKind.OVERVIEW -> {
                val overlay = currentOverlay ?: return@LaunchedEffect
                if (overlay.points.size < 2) return@LaunchedEffect
                controller.onUserGesture()
                frameRouteBounds(
                    map = map,
                    points = overlay.points,
                    marker = controller.marker.value,
                    leftPx = with(density) { (currentSafeLeft + 28.dp).roundToPx() },
                    topPx = with(density) { currentSafeTop.roundToPx() },
                    rightPx = with(density) { (currentSafeRight + 28.dp).roundToPx() },
                    bottomPx = with(density) { currentSafeBottom.roundToPx() },
                )
                delay(CAMERA_ANIM_MILLIS.toLong())
                syncControllerFromMap(map, controller)
            }

            CameraSwitchKind.EASE -> {
                controller.onUserGesture()
                map.animateCamera(
                    CameraUpdateFactory.newCameraPosition(plan.end.toCameraPosition(landingPadding())),
                    CameraSwitchAnimator.EASE_DURATION_MILLIS.toInt(),
                )
                delay(CameraSwitchAnimator.EASE_DURATION_MILLIS)
                controller.syncCamera(
                    lat = plan.end.lat,
                    lon = plan.end.lon,
                    zoom = plan.end.zoom,
                    bearingDeg = plan.end.bearingDeg,
                    pitchDeg = plan.end.pitchDeg,
                )
            }

            CameraSwitchKind.SEARCH_FLIGHT, CameraSwitchKind.RETURN -> {
                controller.onUserGesture()
                if (plan.kind == CameraSwitchKind.SEARCH_FLIGHT) {
                    // If the user had dragged the map away from the vehicle, snap back to the
                    // vehicle first, then start the 3-step climb from there.
                    val target = map.cameraPosition.target
                    if (target != null) {
                        val drift = GeoPoint(target.latitude, target.longitude)
                            .distanceTo(GeoPoint(plan.start.lat, plan.start.lon))
                        if (drift > SNAP_TO_VEHICLE_METERS) {
                            map.moveCamera(
                                CameraUpdateFactory.newCameraPosition(plan.start.toCameraPosition(0.0)),
                            )
                        }
                    }
                }
                val endPadding = if (plan.kind == CameraSwitchKind.RETURN) {
                    vehiclePadding(mapView)
                } else {
                    0.0
                }
                val totalMillis = plan.totalDurationMillis.coerceAtLeast(1L)
                var startNanos = 0L
                while (isActive) {
                    var finished = false
                    withFrameNanos { frameNanos ->
                        if (startNanos == 0L) startNanos = frameNanos
                        val elapsed = (frameNanos - startNanos) / 1_000_000L
                        val progress = (elapsed.toFloat() / totalMillis).coerceIn(0f, 1f)
                        val pose = CameraSwitchAnimator.poseAt(plan, elapsed.toFloat())
                        val padding = if (plan.kind == CameraSwitchKind.RETURN) {
                            verticalPadding(endPadding * progress)
                        } else {
                            landingPadding().map { it * progress }.toDoubleArray()
                        }
                        map.moveCamera(
                            CameraUpdateFactory.newCameraPosition(pose.toCameraPosition(padding)),
                        )
                        finished = elapsed >= totalMillis
                    }
                    if (finished) break
                }
                if (!isActive) return@LaunchedEffect
                map.moveCamera(
                    CameraUpdateFactory.newCameraPosition(
                        plan.end.toCameraPosition(
                            if (plan.kind == CameraSwitchKind.RETURN) verticalPadding(endPadding) else landingPadding(),
                        ),
                    ),
                )
                controller.syncCamera(
                    lat = plan.end.lat,
                    lon = plan.end.lon,
                    zoom = plan.end.zoom,
                    bearingDeg = plan.end.bearingDeg,
                    pitchDeg = plan.end.pitchDeg,
                )
                if (plan.kind == CameraSwitchKind.RETURN) {
                    controller.recenter()
                }
            }
        }
        landingPose = plan.end.takeIf { plan.kind == CameraSwitchKind.SEARCH_FLIGHT || plan.kind == CameraSwitchKind.EASE }
        landingGestures = gestureCount
        currentOnCameraSwitchFinished(request.seq)
    }

    // The preview card grows while route, weather and elevation load: frame the same view again
    // in the free area, unless the user has moved the map.
    LaunchedEffect(mapInstance, previewActive, safeBottom, safeTop) {
        val map = mapInstance ?: return@LaunchedEffect
        if (!previewActive) return@LaunchedEffect
        delay(POI_REFOCUS_DELAY_MILLIS)
        snapshotFlow { currentCameraSwitch }.first { it == null }
        if (gestureCount != landingGestures || controller.isFollowing.value) return@LaunchedEffect
        val overlay = currentOverlay
        val pose = landingPose
        if (currentRouteOverviewActive && overlay != null && overlay.points.size >= 2) {
            frameRouteBounds(
                map = map,
                points = overlay.points,
                marker = controller.marker.value,
                leftPx = with(density) { (currentSafeLeft + 28.dp).roundToPx() },
                topPx = with(density) { currentSafeTop.roundToPx() },
                rightPx = with(density) { (currentSafeRight + 28.dp).roundToPx() },
                bottomPx = with(density) { (currentSafeBottom + 12.dp).roundToPx() },
            )
        } else if (!currentRouteOverviewActive && pose != null) {
            map.animateCamera(CameraUpdateFactory.newCameraPosition(pose.toCameraPosition(landingPadding())), NORTH_ANIM_MILLIS)
        }
    }

    // Update origin & destination map circles whenever overlay changes.
    LaunchedEffect(loadedStyle, routeOverlay) {
        val style = loadedStyle ?: return@LaunchedEffect
        val originSource = style.getSourceAs<GeoJsonSource>(ROUTE_ORIGIN_SOURCE_ID)
        val destSource = style.getSourceAs<GeoJsonSource>(ROUTE_DEST_SOURCE_ID)
        val overlay = routeOverlay

        val altSource = style.getSourceAs<GeoJsonSource>(ROUTE_ALT_SOURCE_ID)
        if (overlay == null) {
            style.getSourceAs<GeoJsonSource>(ROUTE_SOURCE_ID)
                ?.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
            altSource?.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
            originSource?.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
            destSource?.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
            offScreenWaypointOffset = null
            return@LaunchedEffect
        }

        altSource?.setGeoJson(
            FeatureCollection.fromFeatures(
                overlay.alternatives
                    .filter { it.points.size >= 2 }
                    .map { alt ->
                        Feature.fromGeometry(
                            LineString.fromLngLats(alt.points.map { Point.fromLngLat(it.lon, it.lat) }),
                        ).apply { addNumberProperty("routeIndex", alt.routeIndex) }
                    },
            ),
        )

        val originPt = if (overlay.mode == RouteOverlayMode.PREVIEW) overlay.origin else null
        originSource?.setGeoJson(
            if (originPt != null) {
                FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(originPt.lon, originPt.lat)))
            } else {
                FeatureCollection.fromFeatures(emptyList<Feature>())
            },
        )

        val destPt = if (overlay.mode == RouteOverlayMode.PREVIEW || overlay.mode == RouteOverlayMode.ACTIVE) {
            overlay.destination
        } else {
            null
        }
        destSource?.setGeoJson(
            if (destPt != null) {
                FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(destPt.lon, destPt.lat)))
            } else {
                FeatureCollection.fromFeatures(emptyList<Feature>())
            },
        )
        if (destPt == null) {
            offScreenWaypointOffset = null
        }
    }

    // Cache loop geometry only when in LOOP mode.
    val loopGeometry = remember(routeOverlay?.mode, routeOverlay?.routeVersion) {
        val overlay = routeOverlay
        if (overlay != null && overlay.mode == RouteOverlayMode.LOOP && overlay.points.size >= 2) {
            RouteGeometry(overlay.points, closed = true)
        } else {
            null
        }
    }

    // Per-frame loop: interpolate vehicle pose, drive camera, update route line & off-screen dot.
    LaunchedEffect(mapInstance, loadedStyle, controller, loopGeometry) {
        val map = mapInstance ?: return@LaunchedEffect
        val style = loadedStyle
        val playerSource = style?.getSourceAs<GeoJsonSource>(PLAYER_SOURCE_ID)
        val playerLayer = style?.getLayerAs<SymbolLayer>(PLAYER_LAYER_ID)
        val playerAccuracyLayer = style?.getLayerAs<CircleLayer>(PLAYER_ACCURACY_LAYER_ID)
        val playerConeLayer = style?.getLayerAs<SymbolLayer>(PLAYER_CONE_LAYER_ID)
        val routeSource = style?.getSourceAs<GeoJsonSource>(ROUTE_SOURCE_ID)

        var lastFrameNanos = 0L
        var lastRouteNanos = 0L
        var lastApplied: MapCameraState? = null
        var lastPadding = Double.NaN
        var lastMarker: MarkerState? = null
        var lastConeVisible: Boolean? = null
        var lastAccuracyRadiusDp = -1f
        var lastOverlayRef: RouteOverlay? = null
        var lastTailFraction = Float.NaN

        while (isActive) {
            withFrameNanos { frameNanos ->
                val dt = if (lastFrameNanos == 0L) {
                    0.0
                } else {
                    (frameNanos - lastFrameNanos) / 1_000_000_000.0
                }
                lastFrameNanos = frameNanos
                val camera = controller.tick(dt)
                val padding = vehiclePadding(mapView)
                if (controller.isFollowing.value && (camera != lastApplied || padding != lastPadding)) {
                    map.moveCamera(
                        CameraUpdateFactory.newCameraPosition(camera.toCameraPosition(padding)),
                    )
                    lastApplied = camera
                    lastPadding = padding
                }

                val marker = controller.marker.value
                if (marker != null && marker != lastMarker && playerSource != null) {
                    playerSource.setGeoJson(Feature.fromGeometry(Point.fromLngLat(marker.lon, marker.lat)))
                    playerLayer?.setProperties(PropertyFactory.iconRotate(marker.puckBearingDeg.toFloat()))
                    playerConeLayer?.setProperties(PropertyFactory.iconRotate(marker.puckBearingDeg.toFloat()))
                    lastMarker = marker
                }
                val coneVisible = marker != null && currentShowHeadingCone
                if (coneVisible != lastConeVisible) {
                    playerConeLayer?.setProperties(
                        PropertyFactory.visibility(if (coneVisible) Property.VISIBLE else Property.NONE),
                    )
                    lastConeVisible = coneVisible
                }
                val accuracy = currentVehicleAccuracy
                // circleRadius is in dp, whatever the screen density.
                val desiredRadiusDp = if (marker != null && accuracy != null && accuracy in 6f..250f) {
                    val metersPerDp = MapScale.metersPerDp(marker.lat, map.cameraPosition.zoom)
                    (accuracy / metersPerDp).toFloat().coerceIn(18f, 190f)
                } else {
                    0f
                }
                if (abs(desiredRadiusDp - lastAccuracyRadiusDp) > 1.5f || (desiredRadiusDp == 0f && lastAccuracyRadiusDp != 0f)) {
                    playerAccuracyLayer?.setProperties(
                        PropertyFactory.visibility(if (desiredRadiusDp > 0f) Property.VISIBLE else Property.NONE),
                        PropertyFactory.circleRadius(if (desiredRadiusDp > 0f) desiredRadiusDp else 18f),
                    )
                    lastAccuracyRadiusDp = desiredRadiusDp
                }

                val overlay = currentOverlay
                if (overlay != null && style != null && routeSource != null &&
                    frameNanos - lastRouteNanos >= ROUTE_UPDATE_INTERVAL_NANOS
                ) {
                    lastRouteNanos = frameNanos
                    val drawn: Pair<List<GeoPoint>, Float>? = when (overlay.mode) {
                        RouteOverlayMode.PREVIEW -> if (overlay === lastOverlayRef) {
                            null
                        } else {
                            lastOverlayRef = overlay
                            overlay.points to 0f
                        }
                        RouteOverlayMode.ACTIVE -> if (overlay === lastOverlayRef) {
                            null
                        } else {
                            lastOverlayRef = overlay
                            combineTailAndRemaining(overlay.passedTail, overlay.points)
                        }
                        RouteOverlayMode.LOOP -> if (loopGeometry != null && marker != null) {
                            val along = loopGeometry.project(marker.lat, marker.lon).alongMeters
                            val ahead = min(ROUTE_AHEAD_METERS, loopGeometry.totalLengthMeters * 0.8)
                            loopGeometry.slice(along - ROUTE_TAIL_METERS, ROUTE_TAIL_METERS + ahead) to
                                (ROUTE_TAIL_METERS / (ROUTE_TAIL_METERS + ahead)).toFloat()
                        } else {
                            null
                        }
                    }

                    if (drawn != null && drawn.first.size >= 2) {
                        val (linePoints, tailFraction) = drawn
                        routeSource.setGeoJson(
                            Feature.fromGeometry(
                                LineString.fromLngLats(linePoints.map { Point.fromLngLat(it.lon, it.lat) }),
                            ),
                        )
                        if (lastTailFraction.isNaN() || abs(tailFraction - lastTailFraction) > 0.002f) {
                            applyRouteGradient(style, tailFraction)
                            lastTailFraction = tailFraction
                        }
                    }

                    // Off-screen pink dot: shown ONLY when a destination exists (PREVIEW or ACTIVE)
                    // AND the destination falls outside the visible safe rectangle.
                    val dest = if (overlay.mode == RouteOverlayMode.PREVIEW || overlay.mode == RouteOverlayMode.ACTIVE) {
                        overlay.destination
                    } else {
                        null
                    }
                    offScreenWaypointOffset = dest?.let { target ->
                        projectOffScreenToSafePerimeter(
                            map = map,
                            mapView = mapView,
                            target = target,
                            focalY = if (controller.isFollowing.value) {
                                ((mapView.height + vehiclePadding(mapView)) / 2.0).toFloat()
                            } else {
                                mapView.height / 2f
                            },
                            leftInset = with(density) { currentSafeLeft.toPx() },
                            rightInset = with(density) { currentSafeRight.toPx() },
                            topInset = with(density) { currentSafeTop.toPx() },
                            bottomInset = with(density) { currentSafeBottom.toPx() },
                        )
                    }
                }
            }
        }
    }

    Box(modifier = modifier) {
        AndroidView(
            factory = { mapView },
            modifier = Modifier.matchParentSize().onSizeChanged { viewportHeight = it.height },
        )

        // Off-screen destination edge indicator (14 dp pink dot with 2 dp near-black border).
        val dotSize = 14.dp
        val dotRadiusPx = with(density) { (dotSize / 2).roundToPx() }
        if (showOffScreenWaypoint) {
            Box(
                modifier = Modifier
                    .offset {
                        val point = offScreenWaypointOffset ?: Offset.Zero
                        IntOffset(point.x.toInt() - dotRadiusPx, point.y.toInt() - dotRadiusPx)
                    }
                    .size(dotSize)
                    .border(2.dp, Color(DARK_STROKE), CircleShape)
                    .background(Color(ROUTE_PINK), CircleShape),
            )
        }

        val scaleInfo = scaleBarInfo
        if (showScaleBar && scaleInfo != null) {
            MapScaleBar(
                info = scaleInfo,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 14.dp, top = safeTop),
            )
        }
    }
}

@Composable
private fun MapScaleBar(info: ScaleBarInfo, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.Start) {
        OutlinedHudText(
            text = info.label,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = ViceSans,
            outlineWidth = 2.5f,
        )
        Canvas(modifier = Modifier.width(info.widthDp.dp).height(6.dp)) {
            val y = size.height - 1.dp.toPx()
            val stroke = 2.dp.toPx()
            val outline = 4.dp.toPx()
            drawLine(Color(0xB3000000), Offset(0f, y), Offset(size.width, y), outline, StrokeCap.Square)
            drawLine(Color(0xB3000000), Offset(0f, 0f), Offset(0f, y), outline, StrokeCap.Square)
            drawLine(Color(0xB3000000), Offset(size.width, 0f), Offset(size.width, y), outline, StrokeCap.Square)
            drawLine(Color.White, Offset(0f, y), Offset(size.width, y), stroke, StrokeCap.Square)
            drawLine(Color.White, Offset(0f, 0f), Offset(0f, y), stroke, StrokeCap.Square)
            drawLine(Color.White, Offset(size.width, 0f), Offset(size.width, y), stroke, StrokeCap.Square)
        }
    }
}

private fun combineTailAndRemaining(
    tail: List<GeoPoint>,
    remaining: List<GeoPoint>,
): Pair<List<GeoPoint>, Float> {
    if (tail.size < 2) return remaining to 0f
    val combined = ArrayList<GeoPoint>(tail.size + remaining.size)
    combined.addAll(tail)
    val startIdx = if (remaining.isNotEmpty() && remaining.first() == tail.last()) 1 else 0
    for (i in startIdx until remaining.size) {
        combined.add(remaining[i])
    }
    var tailLen = 0.0
    for (i in 1 until tail.size) tailLen += tail[i - 1].distanceTo(tail[i])
    var remLen = 0.0
    for (i in 1 until remaining.size) remLen += remaining[i - 1].distanceTo(remaining[i])
    val total = tailLen + remLen
    val fraction = if (total > 0.0) (tailLen / total).toFloat().coerceIn(0f, 0.95f) else 0f
    return combined to fraction
}

private fun frameRouteBounds(
    map: MapLibreMap,
    points: List<GeoPoint>,
    marker: MarkerState?,
    leftPx: Int,
    topPx: Int,
    rightPx: Int,
    bottomPx: Int,
    animate: Boolean = true,
) {
    val bounds = runCatching {
        LatLngBounds.Builder().apply {
            points.forEach { include(LatLng(it.lat, it.lon)) }
            marker?.let { include(LatLng(it.lat, it.lon)) }
        }.build()
    }.getOrNull() ?: return
    val update = CameraUpdateFactory.newLatLngBounds(bounds, 0.0, 0.0, leftPx, topPx, rightPx, bottomPx)
    if (animate) map.animateCamera(update, CAMERA_ANIM_MILLIS) else map.moveCamera(update)
}

/** Top content padding that anchors the vehicle cursor at [MapCameraConfig.vehicleScreenY]. */
private fun topPadding(mapView: MapView, controller: MapController, coveredBottomPx: Float = 0f): Double {
    val free = if (mapView.height > 0) 1f - coveredBottomPx / mapView.height else 1f
    val y = controller.config.vehicleScreenY.coerceAtMost(free.coerceAtLeast(0.3f)).coerceIn(0.1f, 0.9f)
    return (mapView.height * (2f * y - 1f)).toDouble()
}

/** [topPadding] as left, top, right, bottom: a negative value moves to the bottom side. */
private fun verticalPadding(topPaddingPx: Double): DoubleArray =
    doubleArrayOf(0.0, topPaddingPx.coerceAtLeast(0.0), 0.0, (-topPaddingPx).coerceAtLeast(0.0))

private fun verticalPadding(mapView: MapView, controller: MapController): DoubleArray =
    verticalPadding(topPadding(mapView, controller))

/**
 * Top and bottom padding that center a place in the area left free by the top bar and its card,
 * always leaving [minVisiblePx] of map (a tall card in landscape may cover almost everything).
 */
internal fun poiFocusPadding(heightPx: Int, topPx: Int, bottomPx: Int, minVisiblePx: Int): Pair<Int, Int> {
    val available = (heightPx - minVisiblePx).coerceAtLeast(0)
    val bottom = bottomPx.coerceIn(0, available)
    return topPx.coerceIn(0, available - bottom) to bottom
}

/**
 * Returns `null` when [target] is already visible inside the safe rectangle (the map layer renders
 * it directly on the road). When [target] is outside the safe rectangle, projects it onto the
 * perimeter along the ray from the focal point so it never overlaps top banners or bottom bars.
 */
private fun projectOffScreenToSafePerimeter(
    map: MapLibreMap,
    mapView: MapView,
    target: GeoPoint,
    focalY: Float,
    leftInset: Float,
    rightInset: Float,
    topInset: Float,
    bottomInset: Float,
): Offset? {
    val width = mapView.width.toFloat()
    val height = mapView.height.toFloat()
    if (width <= 0f || height <= 0f) return null
    val camera = map.cameraPosition
    val center = camera.target ?: return null
    val screen = map.projection.toScreenLocation(LatLng(target.lat, target.lon))
    return OffScreenIndicator.place(
        projected = OffScreenIndicator.Point(screen.x, screen.y),
        origin = OffScreenIndicator.Point(width / 2f, focalY),
        safe = OffScreenIndicator.Rect(leftInset, topInset, width - rightInset, height - bottomInset),
        center = GeoPoint(center.latitude, center.longitude),
        target = target,
        bearingDeg = camera.bearing,
    )?.let { Offset(it.x, it.y) }
}

private fun MapCameraState.toCameraPosition(topPaddingPx: Double): CameraPosition =
    CameraPosition.Builder()
        .target(LatLng(lat, lon))
        .zoom(zoom)
        .bearing(bearingDeg)
        .tilt(pitchDeg)
        .padding(verticalPadding(topPaddingPx))
        .build()

private fun CameraPose.toCameraPosition(topPaddingPx: Double): CameraPosition =
    toCameraPosition(verticalPadding(topPaddingPx))

/** [padding]: left, top, right, bottom in px. */
private fun CameraPose.toCameraPosition(padding: DoubleArray): CameraPosition =
    CameraPosition.Builder()
        .target(LatLng(lat, lon))
        .zoom(zoom)
        .bearing(bearingDeg)
        .tilt(pitchDeg)
        .padding(padding)
        .build()

private fun syncControllerFromMap(map: MapLibreMap, controller: MapController) {
    val position = map.cameraPosition
    val target = position.target ?: return
    controller.syncCamera(
        lat = target.latitude,
        lon = target.longitude,
        zoom = position.zoom,
        bearingDeg = position.bearing,
        pitchDeg = position.tilt,
    )
}

private fun installPoiLayers(
    style: Style,
    isNight: Boolean,
    iconDensity: Float,
    iconsVisible: Boolean,
    labelsVisible: Boolean,
    selectedVisible: Boolean,
) {
    // MapLibre drops registered images on every style reload: register all catalog icons each time.
    PoiIconFactory.registerAll(style, iconDensity)

    val sourceId = style.getSource(OPENMAPTILES_SOURCE_ID)?.id
        ?: style.sources.firstOrNull()?.id
        ?: OPENMAPTILES_SOURCE_ID
    val filter = poiValueMatch({ Expression.literal(true) }, Expression.literal(false))
    val iconExpression = poiValueMatch({ Expression.literal(it.iconId) }, Expression.literal(""))
    val sortKeyExpression = poiValueMatch(
        { Expression.literal(it.sortKey) },
        Expression.literal(PoiCatalog.FALLBACK_SORT_KEY),
    )
    // Added before the route layers, so POI icons end up below the pink route and vehicle cursor.

    if (style.getSource(POI_SELECTED_SOURCE_ID) == null) {
        style.addSource(
            GeoJsonSource(
                POI_SELECTED_SOURCE_ID,
                FeatureCollection.fromFeatures(emptyList<Feature>()),
            ),
        )
    }
    if (style.getLayer(POI_SELECTED_LAYER_ID) == null) {
        val selectedLayer = CircleLayer(POI_SELECTED_LAYER_ID, POI_SELECTED_SOURCE_ID).withProperties(
            PropertyFactory.circleRadius(
                Expression.interpolate(
                    Expression.linear(),
                    Expression.zoom(),
                    Expression.stop(14.8f, 16f),
                    Expression.stop(16.5f, 22f),
                    Expression.stop(18f, 28f),
                ),
            ),
            PropertyFactory.circleColor("#FF4D9E"),
            PropertyFactory.circleOpacity(0.22f),
            PropertyFactory.circleStrokeColor("#FF4D9E"),
            PropertyFactory.circleStrokeWidth(2.5f),
            PropertyFactory.circleStrokeOpacity(1f),
            PropertyFactory.visibility(if (selectedVisible) Property.VISIBLE else Property.NONE),
        )
        style.addLayer(selectedLayer)
    }

    if (style.getLayer(POI_ICON_LAYER_ID) == null) {
        // Icon and optional name live in the same symbol so a label never collision-blocks its own
        // icon; textOptional hides only the name when it does not fit.
        val poiLayer = SymbolLayer(POI_ICON_LAYER_ID, sourceId).withSourceLayer(POI_SOURCE_LAYER).withProperties(
            PropertyFactory.iconImage(iconExpression),
            PropertyFactory.iconSize(
                Expression.interpolate(
                    Expression.linear(),
                    Expression.zoom(),
                    Expression.stop(14.8f, 0.42f),
                    Expression.stop(16.5f, 0.56f),
                    Expression.stop(18.0f, 0.68f),
                ),
            ),
            PropertyFactory.iconAllowOverlap(false),
            PropertyFactory.iconIgnorePlacement(false),
            PropertyFactory.iconPadding(10f),
            PropertyFactory.textField(if (labelsVisible) poiLabelExpression() else Expression.literal("")),
            PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
            PropertyFactory.textSize(10.5f),
            PropertyFactory.textOffset(arrayOf(0f, 1.5f)),
            PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
            PropertyFactory.textOptional(true),
            PropertyFactory.textAllowOverlap(false),
            PropertyFactory.textIgnorePlacement(false),
            PropertyFactory.textPadding(4f),
            PropertyFactory.textMaxWidth(9f),
            PropertyFactory.textColor(if (isNight) "#FFFFFF" else "#11141B"),
            PropertyFactory.textHaloColor(if (isNight) "#11141B" else "#F4F5F7"),
            PropertyFactory.textHaloWidth(1.4f),
            PropertyFactory.symbolSortKey(sortKeyExpression),
            PropertyFactory.visibility(if (iconsVisible) Property.VISIBLE else Property.NONE),
        )
        poiLayer.setFilter(filter)
        poiLayer.minZoom = POI_MIN_ZOOM
        style.addLayer(poiLayer)
    }
}

/** POI names appear only from [minZoom] (16.8 by default); below that only the icon is drawn. */
private fun poiLabelExpression(minZoom: Float = POI_LABEL_MIN_ZOOM): Expression = Expression.step(
    Expression.zoom(),
    Expression.literal(""),
    Expression.stop(minZoom, Expression.get("name")),
)

/**
 * Builds a MapLibre `match` expression over `coalesce(get("subclass"), get("class"))` that maps
 * every catalog OSM value through [output] and returns [fallback] for unmapped values.
 */
private fun poiValueMatch(
    output: (PoiCategory) -> Expression,
    fallback: Expression,
): Expression {
    val args = ArrayList<Expression>()
    args.add(Expression.coalesce(Expression.get("subclass"), Expression.get("class")))
    for (category in PoiCatalog.categories) {
        val result = output(category)
        for (value in category.osmValues) {
            args.add(Expression.literal(value))
            args.add(result)
        }
    }
    args.add(fallback)
    return Expression.match(*args.toTypedArray())
}

private fun installRouteLayers(style: Style) {
    if (style.getSource(ROUTE_SOURCE_ID) == null) {
        style.addSource(
            GeoJsonSource(
                ROUTE_SOURCE_ID,
                FeatureCollection.fromFeatures(emptyList<Feature>()),
                GeoJsonOptions().withLineMetrics(true),
            ),
        )
    }
    val tailFraction = (ROUTE_TAIL_METERS / (ROUTE_TAIL_METERS + ROUTE_AHEAD_METERS)).toFloat()
    val width = Expression.interpolate(
        Expression.exponential(1.5f),
        Expression.zoom(),
        Expression.stop(12, 4f),
        Expression.stop(16, 11f),
        Expression.stop(18, 22f),
    )
    val casingWidth = Expression.interpolate(
        Expression.exponential(1.5f),
        Expression.zoom(),
        Expression.stop(12, 6.5f),
        Expression.stop(16, 15f),
        Expression.stop(18, 28f),
    )
    val casing = LineLayer(ROUTE_CASING_LAYER_ID, ROUTE_SOURCE_ID).withProperties(
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        PropertyFactory.lineWidth(casingWidth),
        PropertyFactory.lineGradient(fadeInGradient(ROUTE_EDGE, 0.78f, tailFraction)),
    )
    val line = LineLayer(ROUTE_LAYER_ID, ROUTE_SOURCE_ID).withProperties(
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        PropertyFactory.lineWidth(width),
        PropertyFactory.lineGradient(fadeInGradient(ROUTE_PINK, 1f, tailFraction)),
    )
    if (style.getSource(ROUTE_ALT_SOURCE_ID) == null) {
        style.addSource(
            GeoJsonSource(
                ROUTE_ALT_SOURCE_ID,
                FeatureCollection.fromFeatures(emptyList<Feature>()),
            ),
        )
    }
    if (style.getLayer(ROUTE_ALT_LAYER_ID) == null) {
        val altWidth = Expression.interpolate(
            Expression.exponential(1.5f),
            Expression.zoom(),
            Expression.stop(12, 3f),
            Expression.stop(16, 8f),
            Expression.stop(18, 16f),
        )
        val altLine = LineLayer(ROUTE_ALT_LAYER_ID, ROUTE_ALT_SOURCE_ID).withProperties(
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            PropertyFactory.lineWidth(altWidth),
            PropertyFactory.lineColor(ROUTE_ALT_COLOR),
            PropertyFactory.lineOpacity(0.7f),
        )
        style.addLayer(altLine)
    }
    if (style.getLayer(ROUTE_CASING_LAYER_ID) == null) {
        // Added last so the pink route stays above POI icons, buildings and street labels.
        style.addLayer(casing)
    }
    if (style.getLayer(ROUTE_LAYER_ID) == null) {
        style.addLayerAbove(line, ROUTE_CASING_LAYER_ID)
    }
}

private fun installMarkerLayers(style: Style) {
    if (style.getSource(ROUTE_ORIGIN_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(ROUTE_ORIGIN_SOURCE_ID, FeatureCollection.fromFeatures(emptyList<Feature>())))
    }
    if (style.getLayer(ROUTE_ORIGIN_LAYER_ID) == null) {
        val originLayer = CircleLayer(ROUTE_ORIGIN_LAYER_ID, ROUTE_ORIGIN_SOURCE_ID).withProperties(
            PropertyFactory.circleRadius(6.5f),
            PropertyFactory.circleColor("#FFFFFF"),
            PropertyFactory.circleStrokeWidth(2.5f),
            PropertyFactory.circleStrokeColor("#0B0C0E"),
        )
        style.addLayer(originLayer)
    }

    if (style.getSource(ROUTE_DEST_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(ROUTE_DEST_SOURCE_ID, FeatureCollection.fromFeatures(emptyList<Feature>())))
    }
    if (style.getLayer(ROUTE_DEST_LAYER_ID) == null) {
        val destLayer = CircleLayer(ROUTE_DEST_LAYER_ID, ROUTE_DEST_SOURCE_ID).withProperties(
            PropertyFactory.circleRadius(7.5f),
            PropertyFactory.circleColor("#FF4D9E"),
            PropertyFactory.circleStrokeWidth(2.5f),
            PropertyFactory.circleStrokeColor("#0B0C0E"),
        )
        style.addLayer(destLayer)
    }
}

private fun applyRouteGradient(style: Style, tailFraction: Float) {
    // A newer style may already be loading: the frame loop restarts with it.
    if (!style.isFullyLoaded) return
    style.getLayer(ROUTE_CASING_LAYER_ID)?.setProperties(
        PropertyFactory.lineGradient(fadeInGradient(ROUTE_EDGE, 0.78f, tailFraction)),
    )
    style.getLayer(ROUTE_LAYER_ID)?.setProperties(
        PropertyFactory.lineGradient(fadeInGradient(ROUTE_PINK, 1f, tailFraction)),
    )
}

private fun fadeInGradient(color: Int, alpha: Float, fullAt: Float): Expression {
    val red = (color shr 16) and 0xFF
    val green = (color shr 8) and 0xFF
    val blue = color and 0xFF
    val solid = Expression.rgba(red, green, blue, alpha)
    if (fullAt <= 0.001f) {
        return Expression.interpolate(
            Expression.linear(),
            Expression.lineProgress(),
            Expression.stop(0f, solid),
            Expression.stop(1f, solid),
        )
    }
    val full = fullAt.coerceAtMost(0.98f)
    return Expression.interpolate(
        Expression.linear(),
        Expression.lineProgress(),
        Expression.stop(0f, Expression.rgba(red, green, blue, 0f)),
        Expression.stop(full * 0.35f, Expression.rgba(red, green, blue, alpha * 0.28f)),
        Expression.stop(full, solid),
        Expression.stop(1f, solid),
    )
}

private fun installOverlayMapLayers(style: Style) {
    val anchor = when {
        style.getLayer(ROAD_LABEL_ANCHOR_LAYER_ID) != null -> ROAD_LABEL_ANCHOR_LAYER_ID
        style.getLayer(POI_SELECTED_LAYER_ID) != null -> POI_SELECTED_LAYER_ID
        else -> null
    }
    fun addRasterOverlay(
        sourceId: String,
        layerId: String,
        url: String,
        maxZoom: Float,
        opacity: Float,
        attribution: String,
    ) {
        if (style.getSource(sourceId) == null) {
            val tileSet = TileSet("2.2.0", url).apply {
                minZoom = 0f
                this.maxZoom = maxZoom
                this.attribution = attribution
            }
            style.addSource(RasterSource(sourceId, tileSet, 256))
        }
        if (style.getLayer(layerId) == null) {
            val layer = RasterLayer(layerId, sourceId).withProperties(
                PropertyFactory.rasterOpacity(opacity),
                PropertyFactory.visibility(Property.NONE),
            )
            if (anchor != null) style.addLayerBelow(layer, anchor) else style.addLayer(layer)
        }
    }
    addRasterOverlay(SOURCE_SATELLITE, LAYER_SATELLITE, SATELLITE_TILE_URL, maxZoom = 19f, opacity = 1.0f, attribution = SATELLITE_ATTRIBUTION)
    addRasterOverlay(SOURCE_BIKE, LAYER_BIKE, BIKE_TILE_URL, maxZoom = 18f, opacity = 0.85f, attribution = BIKE_ATTRIBUTION)
    addRasterOverlay(SOURCE_TRANSIT, LAYER_TRANSIT, TRANSIT_TILE_URL, maxZoom = 18f, opacity = 0.90f, attribution = TRANSIT_ATTRIBUTION)
}

private fun applyMapLayerMode(style: Style, mode: MapLayerMode, isNight: Boolean) {
    val isSat = mode == MapLayerMode.SATELLITE
    style.getLayer(LAYER_SATELLITE)?.setProperties(
        PropertyFactory.visibility(if (isSat) Property.VISIBLE else Property.NONE),
    )
    style.getLayer(LAYER_BIKE)?.setProperties(
        PropertyFactory.visibility(if (mode == MapLayerMode.BIKE) Property.VISIBLE else Property.NONE),
    )
    style.getLayer(LAYER_TRANSIT)?.setProperties(
        PropertyFactory.visibility(if (mode == MapLayerMode.TRANSIT) Property.VISIBLE else Property.NONE),
    )
    style.getLayer(BUILDING_3D_LAYER_ID)?.setProperties(
        PropertyFactory.visibility(if (isSat) Property.NONE else Property.VISIBLE),
    )

    // Keep road, place and POI names crisp and readable on top of bright satellite roofs.
    val roadIds = listOf("road_label_minor", "road_label_medium", "road_label_major", "place_neighbourhood", "place_suburb")
    val majorPlaceIds = listOf("place_village", "place_town", "place_city")
    val defaultRoadColor = if (isNight) "#8B93A1" else "#5E5D5A"
    val defaultPlaceColor = if (isNight) "#CBD2DE" else "#383734"
    val defaultHalo = if (isNight) "#101622" else "#CECBC6"

    for (id in roadIds) {
        style.getLayer(id)?.setProperties(
            PropertyFactory.textColor(if (isSat) "#FFFFFF" else defaultRoadColor),
            PropertyFactory.textHaloColor(if (isSat) "#0B0C0E" else defaultHalo),
            PropertyFactory.textHaloWidth(if (isSat) 2.4f else 1.3f),
            PropertyFactory.textHaloBlur(if (isSat) 0.4f else 0.0f),
            PropertyFactory.textOpacity(if (isSat) 1.0f else 0.85f),
        )
    }
    for (id in majorPlaceIds) {
        style.getLayer(id)?.setProperties(
            PropertyFactory.textColor(if (isSat) "#FFFFFF" else defaultPlaceColor),
            PropertyFactory.textHaloColor(if (isSat) "#0B0C0E" else defaultHalo),
            PropertyFactory.textHaloWidth(if (isSat) 2.6f else 1.8f),
            PropertyFactory.textHaloBlur(if (isSat) 0.4f else 0.0f),
            PropertyFactory.textOpacity(1.0f),
        )
    }
    style.getLayer(POI_ICON_LAYER_ID)?.setProperties(
        PropertyFactory.textColor(if (isSat || isNight) "#FFFFFF" else "#11141B"),
        PropertyFactory.textHaloColor(if (isSat) "#0B0C0E" else if (isNight) "#11141B" else "#F4F5F7"),
        PropertyFactory.textHaloWidth(if (isSat) 2.0f else 1.4f),
    )
}

/**
 * Real building heights (ON) for a GTA-style 3D city in navigation, or the original low blocks
 * (OFF) that keep the map flat and readable.
 */
private fun applyBuildingHeights(style: Style, realHeights: Boolean, isNight: Boolean) {
    val layer = style.getLayer(BUILDING_3D_LAYER_ID) ?: return
    if (realHeights) {
        layer.setProperties(
            PropertyFactory.fillExtrusionHeight(
                Expression.min(Expression.literal(200f), Expression.coalesce(Expression.get("render_height"), Expression.literal(8f))),
            ),
            PropertyFactory.fillExtrusionBase(
                Expression.min(Expression.literal(199f), Expression.coalesce(Expression.get("render_min_height"), Expression.literal(0f))),
            ),
            PropertyFactory.fillExtrusionOpacity(
                Expression.interpolate(
                    Expression.linear(),
                    Expression.zoom(),
                    Expression.stop(14f, 0f),
                    Expression.stop(15f, if (isNight) 0.85f else 0.8f),
                ),
            ),
            PropertyFactory.fillExtrusionVerticalGradient(true),
        )
    } else {
        val cap = if (isNight) 8f else 16f
        val factor = if (isNight) 0.3f else 0.45f
        layer.setProperties(
            PropertyFactory.fillExtrusionHeight(
                Expression.min(
                    Expression.literal(cap),
                    Expression.product(Expression.literal(factor), Expression.coalesce(Expression.get("render_height"), Expression.literal(6f))),
                ),
            ),
            PropertyFactory.fillExtrusionBase(
                Expression.min(
                    Expression.literal(cap - 1f),
                    Expression.product(Expression.literal(factor), Expression.coalesce(Expression.get("render_min_height"), Expression.literal(0f))),
                ),
            ),
            PropertyFactory.fillExtrusionOpacity(
                Expression.interpolate(
                    Expression.linear(),
                    Expression.zoom(),
                    Expression.stop(14f, 0f),
                    Expression.stop(15f, if (isNight) 0.55f else 0.5f),
                ),
            ),
            PropertyFactory.fillExtrusionVerticalGradient(false),
        )
    }
}

private fun installSpeedCameraLayer(style: Style, context: Context) {
    if (style.getSource(SPEED_CAMERA_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(SPEED_CAMERA_SOURCE_ID, FeatureCollection.fromFeatures(emptyList<Feature>())))
    }
    if (style.getImage(SPEED_CAMERA_IMAGE_ID) == null) {
        style.addImage(SPEED_CAMERA_IMAGE_ID, createSpeedCameraBitmap(context))
    }
    if (style.getLayer(SPEED_CAMERA_LAYER_ID) == null) {
        style.addLayer(
            SymbolLayer(SPEED_CAMERA_LAYER_ID, SPEED_CAMERA_SOURCE_ID).withProperties(
                PropertyFactory.iconImage(SPEED_CAMERA_IMAGE_ID),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
            ),
        )
    }
}

/** Dark square marker with a pink rim and a white speed camera, in the HUD style. */
private fun createSpeedCameraBitmap(context: Context): Bitmap {
    val density = context.resources.displayMetrics.density
    val size = (24f * density).toInt().coerceAtLeast(40)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = 0xF012151C.toInt()
    canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 2f * density
    paint.color = 0xFFFF4D9E.toInt()
    canvas.drawRect(density, density, size - density, size - density, paint)
    val s = size.toFloat()
    paint.color = 0xFFFFFFFF.toInt()
    paint.strokeWidth = 1.6f * density
    canvas.drawRect(s * 0.18f, s * 0.32f, s * 0.68f, s * 0.62f, paint)
    canvas.drawCircle(s * 0.43f, s * 0.47f, s * 0.08f, paint)
    paint.style = Paint.Style.FILL
    val lens = android.graphics.Path().apply {
        moveTo(s * 0.68f, s * 0.38f)
        lineTo(s * 0.84f, s * 0.32f)
        lineTo(s * 0.84f, s * 0.62f)
        lineTo(s * 0.68f, s * 0.56f)
        close()
    }
    canvas.drawPath(lens, paint)
    paint.style = Paint.Style.STROKE
    canvas.drawLine(s * 0.34f, s * 0.62f, s * 0.34f, s * 0.8f, paint)
    return bitmap
}

private fun installSearchPinLayer(style: Style, context: Context) {
    if (style.getSource(SEARCH_PIN_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(SEARCH_PIN_SOURCE_ID, FeatureCollection.fromFeatures(emptyList<Feature>())))
    }
    if (style.getImage(SEARCH_PIN_IMAGE_ID) == null) {
        style.addImage(SEARCH_PIN_IMAGE_ID, createSearchPinBitmap(context))
    }
    if (style.getLayer(SEARCH_PIN_LAYER_ID) == null) {
        val layer = SymbolLayer(SEARCH_PIN_LAYER_ID, SEARCH_PIN_SOURCE_ID).withProperties(
            PropertyFactory.iconImage(SEARCH_PIN_IMAGE_ID),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
            PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            PropertyFactory.textField(Expression.get("title")),
            PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
            PropertyFactory.textSize(11.5f),
            PropertyFactory.textOffset(arrayOf(0f, 0.35f)),
            PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
            PropertyFactory.textOptional(true),
            PropertyFactory.textAllowOverlap(false),
            PropertyFactory.textIgnorePlacement(false),
            PropertyFactory.textMaxWidth(10f),
            PropertyFactory.textColor("#FFFFFF"),
            PropertyFactory.textHaloColor("#0B0C0E"),
            PropertyFactory.textHaloWidth(2.0f),
        )
        style.addLayer(layer)
    }
}

/** Crisp pink teardrop map pin with dark rim and white dot for search results. */
private fun createSearchPinBitmap(context: Context): Bitmap {
    val density = context.resources.displayMetrics.density
    val width = (28f * density).toInt().coerceAtLeast(48)
    val height = (34f * density).toInt().coerceAtLeast(58)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = width / 2f
    val r = width * 0.38f
    val cy = r + 2f * density

    val tipY = height - 2f * density
    val d = (tipY - cy).coerceAtLeast(r * 1.15f)
    val betaDeg = Math.toDegrees(kotlin.math.acos((r / d).toDouble().coerceIn(-1.0, 1.0))).toFloat()
    val circleRect = RectF(cx - r, cy - r, cx + r, cy + r)
    val pinPath = Path().apply {
        arcTo(circleRect, 90f + betaDeg, 360f - 2f * betaDeg, true)
        lineTo(cx, tipY)
        close()
    }
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ROUTE_PINK
    }
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * density
        color = DARK_STROKE
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(pinPath, fill)
    canvas.drawPath(pinPath, stroke)

    val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = android.graphics.Color.WHITE
    }
    canvas.drawCircle(cx, cy, r * 0.38f, dot)
    return bitmap
}

private fun installPlayerLayer(style: Style, context: Context) {
    if (style.getSource(PLAYER_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(PLAYER_SOURCE_ID, FeatureCollection.fromFeatures(emptyList<Feature>())))
    }
    if (style.getImage(PLAYER_IMAGE_ID) == null) {
        style.addImage(PLAYER_IMAGE_ID, createPlayerMarkerBitmap(context))
    }
    if (style.getImage(PLAYER_CONE_IMAGE_ID) == null) {
        style.addImage(PLAYER_CONE_IMAGE_ID, createHeadingConeBitmap(context))
    }
    if (style.getLayer(PLAYER_ACCURACY_LAYER_ID) == null) {
        val accuracyLayer = CircleLayer(PLAYER_ACCURACY_LAYER_ID, PLAYER_SOURCE_ID).withProperties(
            PropertyFactory.circleRadius(24f),
            PropertyFactory.circleColor("#FF4D9E"),
            PropertyFactory.circleOpacity(0.14f),
            PropertyFactory.circleStrokeColor("#FF4D9E"),
            PropertyFactory.circleStrokeOpacity(0.45f),
            PropertyFactory.circleStrokeWidth(1.2f),
            PropertyFactory.circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_MAP),
            PropertyFactory.visibility(Property.NONE),
        )
        style.addLayer(accuracyLayer)
    }
    if (style.getLayer(PLAYER_CONE_LAYER_ID) == null) {
        val coneLayer = SymbolLayer(PLAYER_CONE_LAYER_ID, PLAYER_SOURCE_ID).withProperties(
            PropertyFactory.iconImage(PLAYER_CONE_IMAGE_ID),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
            PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP),
            PropertyFactory.iconRotate(0f),
            PropertyFactory.visibility(Property.NONE),
        )
        style.addLayer(coneLayer)
    }
    if (style.getLayer(PLAYER_LAYER_ID) == null) {
        val layer = SymbolLayer(PLAYER_LAYER_ID, PLAYER_SOURCE_ID).withProperties(
            PropertyFactory.iconImage(PLAYER_IMAGE_ID),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
            PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
            PropertyFactory.iconRotate(0f),
        )
        style.addLayer(layer)
    }
}

/** Translucent pink radial beam pointing north from bitmap center for Explore heading feedback. */
private fun createHeadingConeBitmap(context: Context): Bitmap {
    val density = context.resources.displayMetrics.density
    val size = (104f * density).toInt().coerceAtLeast(180)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val center = size / 2f
    val radius = size * 0.46f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        shader = RadialGradient(
            center,
            center,
            radius,
            intArrayOf(
                android.graphics.Color.argb(120, 255, 77, 158),
                android.graphics.Color.argb(0, 255, 77, 158),
            ),
            floatArrayOf(0.08f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
    val rect = RectF(center - radius, center - radius, center + radius, center + radius)
    // Centered straight up (north = -90 deg), 56 deg field-of-view fan.
    canvas.drawArc(rect, -118f, 56f, true, paint)
    return bitmap
}

/**
 * Vehicle cursor: solid near-black disc with a thin light rim and a pure white directional arrow.
 */
private fun createPlayerMarkerBitmap(context: Context): Bitmap {
    val density = context.resources.displayMetrics.density
    val size = (34f * density).toInt().coerceAtLeast(68)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val center = size / 2f
    val rim = 1.6f * density

    val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = android.graphics.Color.parseColor("#D9DADC")
    }
    canvas.drawCircle(center, center, center - 0.5f, rimPaint)

    val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = DARK_STROKE
    }
    canvas.drawCircle(center, center, center - 0.5f - rim, discPaint)

    val arrow = Path().apply {
        moveTo(center, size * 0.22f)
        lineTo(size * 0.72f, size * 0.74f)
        lineTo(center, size * 0.62f)
        lineTo(size * 0.28f, size * 0.74f)
        close()
    }
    val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = android.graphics.Color.WHITE
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(arrow, arrowPaint)

    return bitmap
}
