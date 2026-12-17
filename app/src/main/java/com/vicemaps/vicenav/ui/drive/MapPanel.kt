package com.vicemaps.vicenav.ui.drive

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.map.MapCameraState
import com.vicemaps.vicenav.map.MapController
import com.vicemaps.vicenav.map.MarkerState
import com.vicemaps.vicenav.map.PoiCatalog
import com.vicemaps.vicenav.map.PoiCategory
import com.vicemaps.vicenav.map.PoiIconFactory
import com.vicemaps.vicenav.map.PoiSelection
import com.vicemaps.vicenav.map.RouteGeometry
import com.vicemaps.vicenav.themes.LoadedTheme
import com.vicemaps.vicenav.themes.ThemeRepository
import kotlinx.coroutines.isActive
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
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private const val PLAYER_SOURCE_ID = "vicenav-player-source"
private const val PLAYER_LAYER_ID = "vicenav-player-layer"
private const val PLAYER_IMAGE_ID = "vicenav-player-icon"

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

/** Street-name layer of the bundled styles, hidden while following in driving mode. */
private const val ROAD_LABEL_LAYER_ID = "road_label_major"

/** Vector source id used by the bundled OpenFreeMap styles (OpenMapTiles schema). */
private const val OPENMAPTILES_SOURCE_ID = "openmaptiles"
private const val POI_SOURCE_LAYER = "poi"
private const val POI_ICON_LAYER_ID = "vicenav-poi-icons"
private const val POI_SELECTED_LAYER_ID = "vicenav-poi-selected"
private const val POI_SELECTED_SOURCE_ID = "vicenav-poi-selected-source"
private const val POI_MIN_ZOOM = 14.8f
private const val POI_LABEL_MIN_ZOOM = 16.8f
private const val POI_TAP_TOLERANCE_DP = 16f
private const val POI_FOCUS_ANIM_MILLIS = 620

private const val ROUTE_PINK = 0xFFFF4D9E.toInt()
private const val ROUTE_EDGE = 0xFFFFE0F0.toInt()
private const val DARK_STROKE = 0xFF0B0C0E.toInt()

private const val ROUTE_TAIL_METERS = 40.0
private const val ROUTE_AHEAD_METERS = 900.0
private const val ROUTE_UPDATE_INTERVAL_NANOS = 50_000_000L
private const val CAMERA_ANIM_MILLIS = 700
private const val NORTH_ANIM_MILLIS = 380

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
    poiIconsEnabled: Boolean,
    poiLabelsEnabled: Boolean,
    poiClickEnabled: Boolean,
    selectedPoi: PoiSelection?,
    poiFocusSeq: Int,
    onPoiSelected: (PoiSelection) -> Unit,
    onPoiCleared: () -> Unit,
    attributionTint: Int,
    onUserGesture: () -> Unit,
    onMapLongPress: (GeoPoint) -> Unit,
    modifier: Modifier = Modifier,
    safeTop: Dp = 128.dp,
    safeBottom: Dp = 100.dp,
    safeLeft: Dp = 20.dp,
    safeRight: Dp = 20.dp,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    val currentOnUserGesture by rememberUpdatedState(onUserGesture)
    val currentOnMapLongPress by rememberUpdatedState(onMapLongPress)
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
    val following by controller.isFollowing.collectAsState()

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
                mapView.onDestroy()
                destroyed = true
            }
        }
    }

    var mapInstance by remember { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyle by remember { mutableStateOf<Style?>(null) }
    // Clamped edge dot offset (px); non-null ONLY when destination is set and off-screen.
    var offScreenWaypointOffset by remember { mutableStateOf<Offset?>(null) }
    val showOffScreenWaypoint by remember { derivedStateOf { offScreenWaypointOffset != null } }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { map ->
            map.uiSettings.apply {
                setCompassEnabled(false)
                setLogoEnabled(false)
                setAttributionEnabled(true)
                setAttributionGravity(Gravity.BOTTOM or Gravity.END)
                val margin = (8 * context.resources.displayMetrics.density).toInt()
                setAttributionMargins(0, 0, margin, margin)
                setAttributionTintColor(attributionTint)
                setRotateGesturesEnabled(true)
                setTiltGesturesEnabled(true)
                setZoomGesturesEnabled(true)
                setScrollGesturesEnabled(true)
                setDoubleTapGesturesEnabled(true)
            }
            map.addOnMoveListener(object : MapLibreMap.OnMoveListener {
                override fun onMoveBegin(detector: MoveGestureDetector) = currentOnUserGesture()
                override fun onMove(detector: MoveGestureDetector) = Unit
                override fun onMoveEnd(detector: MoveGestureDetector) = Unit
            })
            map.addOnRotateListener(object : MapLibreMap.OnRotateListener {
                override fun onRotateBegin(detector: RotateGestureDetector) = currentOnUserGesture()
                override fun onRotate(detector: RotateGestureDetector) = Unit
                override fun onRotateEnd(detector: RotateGestureDetector) = Unit
            })
            map.addOnScaleListener(object : MapLibreMap.OnScaleListener {
                override fun onScaleBegin(detector: StandardScaleGestureDetector) = currentOnUserGesture()
                override fun onScale(detector: StandardScaleGestureDetector) = Unit
                override fun onScaleEnd(detector: StandardScaleGestureDetector) = Unit
            })
            map.addOnShoveListener(object : MapLibreMap.OnShoveListener {
                override fun onShoveBegin(detector: ShoveGestureDetector) = currentOnUserGesture()
                override fun onShove(detector: ShoveGestureDetector) = Unit
                override fun onShoveEnd(detector: ShoveGestureDetector) = Unit
            })
            map.addOnMapClickListener { latLng ->
                if (!currentPoiClickEnabled || !currentPoiIconsEnabled) {
                    return@addOnMapClickListener false
                }
                val screen = map.projection.toScreenLocation(latLng)
                if (screen.x.isNaN() || screen.y.isNaN()) return@addOnMapClickListener false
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
                                categoryLabel = match.category.label,
                                iconId = match.category.iconId,
                                location = GeoPoint(point.latitude(), point.longitude()),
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
            map.addOnCameraIdleListener {
                if (!controller.isFollowing.value) {
                    val position = map.cameraPosition
                    position.target?.let { target ->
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
                    controller.camera.value.toCameraPosition(topPadding(mapView, controller)),
                ),
            )
            mapInstance = map
        }
    }

    // Apply Day / Night style JSON and reinstall overlay layers.
    val styleJson = theme?.styleJson
    LaunchedEffect(mapInstance, styleJson) {
        val map = mapInstance ?: return@LaunchedEffect
        val json = styleJson ?: return@LaunchedEffect
        loadedStyle = null
        val isNight = theme?.config?.id == ThemeRepository.NIGHT_THEME_ID
        val iconDensity = density.density
        map.setStyle(Style.Builder().fromJson(json)) { style ->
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
            installPlayerLayer(style, context)
            loadedStyle = style
        }
    }

    // Hide street labels while following in driving mode; show while exploring.
    LaunchedEffect(loadedStyle, following) {
        loadedStyle?.getLayer(ROAD_LABEL_LAYER_ID)?.setProperties(
            PropertyFactory.visibility(if (following) Property.NONE else Property.VISIBLE),
        )
    }

    // POI visibility: icons follow the persisted setting; names only in Explore/Searching
    // (hidden in Navigating via an empty text-field) and only from zoom 16.8.
    LaunchedEffect(loadedStyle, poiIconsEnabled, poiLabelsEnabled, selectedPoi) {
        val style = loadedStyle ?: return@LaunchedEffect
        style.getLayer(POI_ICON_LAYER_ID)?.setProperties(
            PropertyFactory.visibility(if (poiIconsEnabled) Property.VISIBLE else Property.NONE),
            PropertyFactory.textField(
                if (poiIconsEnabled && poiLabelsEnabled) poiLabelExpression() else Expression.literal(""),
            ),
        )
        style.getLayer(POI_SELECTED_LAYER_ID)?.setProperties(
            PropertyFactory.visibility(
                if (poiIconsEnabled && selectedPoi != null) Property.VISIBLE else Property.NONE,
            ),
        )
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
    LaunchedEffect(mapInstance, poiFocusSeq) {
        val map = mapInstance ?: return@LaunchedEffect
        if (poiFocusSeq <= 0) return@LaunchedEffect
        val poi = currentSelectedPoi ?: return@LaunchedEffect
        currentOnUserGesture()
        val topPx = with(density) { (currentSafeTop + 16.dp).roundToPx() }
        val bottomPx = with(density) { (currentSafeBottom + 72.dp).roundToPx() }
        val position = CameraPosition.Builder()
            .target(LatLng(poi.location.lat, poi.location.lon))
            .zoom(maxOf(map.cameraPosition.zoom, 17.0))
            .bearing(0.0)
            .tilt(0.0)
            .padding(0.0, topPx.toDouble(), 0.0, bottomPx.toDouble())
            .build()
        map.animateCamera(CameraUpdateFactory.newCameraPosition(position), POI_FOCUS_ANIM_MILLIS)
    }

    // Compass tap: smoothly rotate map bearing back to North (0°).
    LaunchedEffect(mapInstance, northResetSeq) {
        val map = mapInstance ?: return@LaunchedEffect
        if (northResetSeq <= 0) return@LaunchedEffect
        map.animateCamera(CameraUpdateFactory.bearingTo(0.0), NORTH_ANIM_MILLIS)
    }

    // Overview button in Navigating: flat north-up view of the remaining route.
    LaunchedEffect(mapInstance, overviewSeq) {
        val map = mapInstance ?: return@LaunchedEffect
        if (overviewSeq <= 0) return@LaunchedEffect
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
        )
    }

    // RoutePreview: flat north-up framing of the entire route with asymmetric padding.
    val previewVersion = if (routeOverlay?.mode == RouteOverlayMode.PREVIEW) routeOverlay.routeVersion else -1
    LaunchedEffect(mapInstance, previewVersion) {
        val map = mapInstance ?: return@LaunchedEffect
        if (previewVersion < 0) return@LaunchedEffect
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
                    .filter { it.size >= 2 }
                    .map { points ->
                        Feature.fromGeometry(
                            LineString.fromLngLats(points.map { Point.fromLngLat(it.lon, it.lat) }),
                        )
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
        val routeSource = style?.getSourceAs<GeoJsonSource>(ROUTE_SOURCE_ID)

        var lastFrameNanos = 0L
        var lastRouteNanos = 0L
        var lastApplied: MapCameraState? = null
        var lastPadding = Double.NaN
        var lastMarker: MarkerState? = null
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
                val padding = topPadding(mapView, controller)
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
                    playerLayer?.setProperties(PropertyFactory.iconRotate(marker.bearingDeg.toFloat()))
                    lastMarker = marker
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
                                mapView.height * controller.config.vehicleScreenY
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
        AndroidView(factory = { mapView }, modifier = Modifier.matchParentSize())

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
) {
    val bounds = runCatching {
        LatLngBounds.Builder().apply {
            points.forEach { include(LatLng(it.lat, it.lon)) }
            marker?.let { include(LatLng(it.lat, it.lon)) }
        }.build()
    }.getOrNull() ?: return
    map.animateCamera(
        CameraUpdateFactory.newLatLngBounds(bounds, 0.0, 0.0, leftPx, topPx, rightPx, bottomPx),
        CAMERA_ANIM_MILLIS,
    )
}

/** Top content padding that anchors the vehicle cursor at [MapCameraConfig.vehicleScreenY]. */
private fun topPadding(mapView: MapView, controller: MapController): Double {
    val y = controller.config.vehicleScreenY.coerceIn(0.5f, 0.9f)
    return (mapView.height * (2f * y - 1f)).toDouble().coerceAtLeast(0.0)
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
    val left = leftInset
    val right = width - rightInset
    val top = topInset
    val bottom = height - bottomInset
    if (right <= left || bottom <= top) return null

    val screen = map.projection.toScreenLocation(LatLng(target.lat, target.lon))
    if (screen.x.isNaN() || screen.y.isNaN()) return null

    // Already visible on screen inside the safe rectangle: hide the edge indicator.
    if (screen.x in left..right && screen.y in top..bottom) return null

    val originX = width / 2f
    val originY = focalY.coerceIn(top, bottom)
    val dx = screen.x - originX
    val dy = screen.y - originY
    var scale = 1f
    if (abs(dx) > 1e-3f) scale = min(scale, ((if (dx > 0) right else left) - originX) / dx)
    if (abs(dy) > 1e-3f) scale = min(scale, ((if (dy > 0) bottom else top) - originY) / dy)
    val clampedX = (originX + dx * scale).coerceIn(left, right)
    val clampedY = (originY + dy * scale).coerceIn(top, bottom)
    return Offset(clampedX, clampedY)
}

private fun MapCameraState.toCameraPosition(topPaddingPx: Double): CameraPosition =
    CameraPosition.Builder()
        .target(LatLng(lat, lon))
        .zoom(zoom)
        .bearing(bearingDeg)
        .tilt(pitchDeg)
        .padding(0.0, topPaddingPx, 0.0, 0.0)
        .build()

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

/** POI names appear only from zoom 16.8; below that an empty string leaves just the icon. */
private fun poiLabelExpression(): Expression = Expression.step(
    Expression.zoom(),
    Expression.literal(""),
    Expression.stop(POI_LABEL_MIN_ZOOM, Expression.get("name")),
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

private fun installPlayerLayer(style: Style, context: Context) {
    if (style.getSource(PLAYER_SOURCE_ID) == null) {
        style.addSource(GeoJsonSource(PLAYER_SOURCE_ID, FeatureCollection.fromFeatures(emptyList<Feature>())))
    }
    if (style.getImage(PLAYER_IMAGE_ID) == null) {
        style.addImage(PLAYER_IMAGE_ID, createPlayerMarkerBitmap(context))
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
