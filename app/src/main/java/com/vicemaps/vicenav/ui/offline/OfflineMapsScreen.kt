package com.vicemaps.vicenav.ui.offline

import com.vicemaps.vicenav.i18n.L10n
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.map.MapCameraConfig
import com.vicemaps.vicenav.map.MapController
import com.vicemaps.vicenav.map.MapScale
import com.vicemaps.vicenav.offline.OfflineMapDownloader
import com.vicemaps.vicenav.offline.OfflineRegion
import com.vicemaps.vicenav.themes.LoadedTheme
import com.vicemaps.vicenav.ui.components.HudInk
import com.vicemaps.vicenav.ui.components.HudLabel
import com.vicemaps.vicenav.ui.components.HudPanel
import com.vicemaps.vicenav.ui.components.HudStyle
import com.vicemaps.vicenav.ui.components.MapBackButton
import com.vicemaps.vicenav.ui.drive.MapPanel
import com.vicemaps.vicenav.ui.drive.OfflineUiState
import com.vicemaps.vicenav.ui.theme.LocalVicePalette
import com.vicemaps.vicenav.ui.theme.ViceSans
import java.util.Locale

/** The circle sits in the upper part of the screen, above the panel (fraction of the height). */
private const val CENTER_Y = 0.3f
private const val PANEL_MAX_HEIGHT = 0.5f
private const val START_ZOOM = 13.0

/** Below this height (landscape phones) the whole panel scrolls, not only the list of areas. */
private val COMPACT_HEIGHT = 560.dp

/**
 * Offline maps manager: a pannable map with a fixed radius circle at the center; drag the map
 * onto the area to keep, pick the radius and press "SCARICA AREA". Downloaded tiles stay in the
 * local cache and are served by the loopback proxy with no network.
 *
 * A partial area shows "RIPRENDI"; the optional actions are hidden while their callback is null.
 */
@Composable
fun OfflineMapsScreen(
    theme: LoadedTheme?,
    offline: OfflineUiState,
    initialCenter: GeoPoint,
    onClose: () -> Unit,
    onRadiusChange: (Float) -> Unit,
    onDownload: (GeoPoint) -> Unit,
    onDeleteRegion: (String) -> Unit,
    modifier: Modifier = Modifier,
    onResumeRegion: ((OfflineRegion) -> Unit)? = null,
    onCancelDownload: (() -> Unit)? = null,
    onClearCache: (() -> Unit)? = null,
) {
    val palette = LocalVicePalette.current
    val controller = remember {
        MapController(MapCameraConfig(vehicleScreenY = CENTER_Y)).apply {
            onUserGesture()
            syncCamera(initialCenter.lat, initialCenter.lon, START_ZOOM, 0.0, 0.0)
        }
    }
    val camera by controller.camera.collectAsStateWithLifecycle()
    val centerPoint = GeoPoint(camera.lat, camera.lon)
    val radius = offline.radiusKm
    val estimateTiles = remember(centerPoint, radius) {
        OfflineMapDownloader.estimateTileCount(centerPoint, radius.toDouble())
    }
    val estimateMb = remember(centerPoint, radius) {
        OfflineMapDownloader.estimateBytes(centerPoint, radius.toDouble()) / 1_000_000f
    }
    // The controller is synced only when the map stops: the circle follows every camera frame.
    var liveCenter by remember { mutableStateOf(initialCenter) }
    var liveZoom by remember { mutableStateOf(START_ZOOM) }
    var panelHeightPx by remember { mutableIntStateOf(0) }
    var confirmDeleteId by remember { mutableStateOf<String?>(null) }
    val busy = offline.downloading || offline.clearingCache

    BoxWithConstraints(modifier = modifier.fillMaxSize().background(palette.background)) {
        val panelMaxHeight = maxHeight * PANEL_MAX_HEIGHT
        val compact = maxHeight < COMPACT_HEIGHT
        val panelScroll = rememberScrollState()
        val circleRadius = minOf(maxWidth * 0.42f, maxHeight * 0.18f)
        // Depends on the radius, not on the position, so panning never changes the zoom.
        val fitZoom = remember(radius, circleRadius) {
            MapScale.zoomFor(liveCenter.lat, radius * 1000.0, circleRadius.value.toDouble())
        }
        MapPanel(
            theme = theme,
            controller = controller,
            routeOverlay = null,
            northResetSeq = 0,
            overviewSeq = 0,
            poiIconsEnabled = true,
            poiLabelsEnabled = true,
            poiClickEnabled = false,
            selectedPoi = null,
            poiFocusSeq = 0,
            onPoiSelected = {},
            onPoiCleared = {},
            attributionTint = palette.muted.toArgb(),
            onUserGesture = { controller.onUserGesture() },
            onMapLongPress = {},
            modifier = Modifier.fillMaxSize(),
            safeTop = 96.dp,
            safeBottom = 320.dp,
            safeLeft = 16.dp,
            safeRight = 16.dp,
            attributionBottom = with(LocalDensity.current) { panelHeightPx.toDp() } + 8.dp,
            fitZoom = fitZoom,
            tiltEnabled = false,
            onCameraMove = { center, zoom ->
                liveCenter = center
                liveZoom = zoom
            },
        )

        // Radius circle drawn at the map center, at the scale of the map (the area to download).
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radiusPx = (radius * 1000.0 / MapScale.metersPerDp(liveCenter.lat, liveZoom)).toFloat().dp.toPx()
            val center = Offset(size.width / 2f, size.height * CENTER_Y)
            drawCircle(color = HudStyle.Pink.copy(alpha = 0.10f), radius = radiusPx, center = center)
            drawCircle(
                color = HudStyle.Pink,
                radius = radiusPx,
                center = center,
                style = Stroke(width = 2.dp.toPx()),
            )
            drawCircle(color = Color.White, radius = 3.dp.toPx(), center = center)
        }

        // Top bar: back + title.
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(start = 12.dp, top = 12.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MapBackButton(onClick = onClose)
            Spacer(modifier = Modifier.width(10.dp))
            HudPanel(
                topAccent = true,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            ) {
                HudLabel(text = L10n.t("Mappe offline"), fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }

        // Bottom panel: radius slider, estimate, download button and saved areas.
        HudPanel(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .onSizeChanged { panelHeightPx = it.height }
                .navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .heightIn(max = panelMaxHeight),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        ) {
            val panelContent = Modifier.fillMaxWidth()
            Column(modifier = if (compact) panelContent.verticalScroll(panelScroll) else panelContent) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HudLabel(
                        text = L10n.t("Raggio"),
                        color = HudStyle.Muted,
                        fontSize = 12.sp,
                        letterSpacing = 0.8.sp,
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = "${radius.toInt()} km",
                        color = HudStyle.Text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = ViceSans,
                    )
                }
                Slider(
                    value = radius,
                    onValueChange = onRadiusChange,
                    enabled = !busy,
                    valueRange = OfflineMapDownloader.MIN_RADIUS_KM..OfflineMapDownloader.MAX_RADIUS_KM,
                    steps = (OfflineMapDownloader.MAX_RADIUS_KM - OfflineMapDownloader.MIN_RADIUS_KM).toInt() - 1,
                    colors = SliderDefaults.colors(
                        thumbColor = HudStyle.Pink,
                        activeTrackColor = HudStyle.Pink,
                        inactiveTrackColor = HudStyle.SubtleBorder,
                    ),
                )
                Text(
                    text = L10n.f("≈ {0} tile • ≈ {1} MB", estimateTiles, String.format(L10n.locale, "%.0f", estimateMb)) +
                        "  •  " + String.format(Locale.US, "%.4f, %.4f", centerPoint.lat, centerPoint.lon),
                    color = HudStyle.Muted,
                    fontSize = 12.sp,
                    fontFamily = ViceSans,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (offline.downloading) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = L10n.f("Scaricamento {0} / {1}", offline.downloadedTiles, offline.totalTiles),
                        color = HudStyle.Text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = ViceSans,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    val progress = if (offline.totalTiles > 0) {
                        (offline.downloadedTiles.toFloat() / offline.totalTiles).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                        color = HudStyle.Pink,
                        trackColor = HudStyle.SubtleBorder,
                    )
                }
                offline.error?.let { message ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = message,
                        color = HudStyle.DangerRed,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = ViceSans,
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                val canCancel = offline.downloading && onCancelDownload != null
                val buttonEnabled = !busy || canCancel
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(HudStyle.PanelShape)
                        .background(if (busy) HudStyle.SurfaceSecondary else HudStyle.Pink)
                        .clickable(enabled = buttonEnabled, role = Role.Button) {
                            // Not the synced center: it is stale while the map is still gliding.
                            if (canCancel) onCancelDownload?.invoke() else onDownload(liveCenter)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = when {
                            canCancel -> L10n.t("INTERROMPI DOWNLOAD")
                            offline.downloading -> L10n.t("SCARICAMENTO...")
                            else -> L10n.t("SCARICA AREA")
                        },
                        color = when {
                            canCancel -> HudStyle.Text
                            busy -> HudStyle.Muted
                            else -> HudInk
                        },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = ViceSans,
                    )
                }
                // The list scrolls, the controls above stay in place.
                Column(
                    modifier = if (compact) {
                        Modifier
                    } else {
                        Modifier.weight(1f, fill = false).verticalScroll(panelScroll)
                    },
                ) {
                    if (offline.regions.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        HudLabel(
                            text = L10n.t("Aree scaricate"),
                            color = HudStyle.Muted,
                            fontSize = 12.sp,
                            letterSpacing = 0.8.sp,
                        )
                        offline.regions.forEach { region ->
                            OfflineRegionRow(
                                region = region,
                                enabled = !busy,
                                confirmingDelete = confirmDeleteId == region.id,
                                onAskDelete = { confirmDeleteId = region.id },
                                onCancelDelete = { confirmDeleteId = null },
                                onDelete = {
                                    confirmDeleteId = null
                                    onDeleteRegion(region.id)
                                },
                                onResume = onResumeRegion?.let { resume -> { resume(region) } },
                            )
                        }
                    }
                    offline.cache?.let { cache ->
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = L10n.f("Spazio usato: {0}", formatSize(cache.totalBytes)),
                                    color = HudStyle.Text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = ViceSans,
                                )
                                Text(
                                    text = L10n.f(
                                        "Cache {0} • Liberi {1}",
                                        formatSize(cache.temporaryBytes),
                                        formatSize(cache.freeBytes),
                                    ),
                                    color = HudStyle.Muted,
                                    fontSize = 11.sp,
                                    fontFamily = ViceSans,
                                )
                            }
                            if (onClearCache != null) {
                                PanelButton(
                                    text = L10n.t("SVUOTA CACHE"),
                                    enabled = !busy && cache.temporaryBytes > 0L,
                                    onClick = onClearCache,
                                )
                            }
                        }
                        Text(
                            text = L10n.t("Svuotare la cache non elimina le aree scaricate."),
                            color = HudStyle.Muted,
                            fontSize = 11.sp,
                            fontFamily = ViceSans,
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = L10n.t("Sposta la mappa per scegliere il centro. Senza rete restano visibili mappa e POI dell'area scaricata."),
                        color = HudStyle.Muted,
                        fontSize = 11.sp,
                        fontFamily = ViceSans,
                    )
                }
            }
        }
    }
}

/** A saved area: size, "RIPRENDI" when partial, and delete with an inline confirmation. */
@Composable
private fun OfflineRegionRow(
    region: OfflineRegion,
    enabled: Boolean,
    confirmingDelete: Boolean,
    onAskDelete: () -> Unit,
    onCancelDelete: () -> Unit,
    onDelete: () -> Unit,
    onResume: (() -> Unit)?,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (confirmingDelete) {
                    L10n.t("Eliminare quest'area?")
                } else {
                    L10n.f("Raggio {0} km • {1} tile • ", region.radiusKm.toInt(), region.tiles) +
                        formatSize(region.bytes)
                },
                color = HudStyle.Text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = ViceSans,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (region.isComplete) {
                    String.format(Locale.US, "%.4f, %.4f", region.lat, region.lon)
                } else {
                    L10n.f("Incompleta • mancano {0} tile", region.missingTiles)
                },
                color = if (region.isComplete) HudStyle.Muted else HudStyle.Pink,
                fontSize = 11.sp,
                fontFamily = ViceSans,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (confirmingDelete) {
            PanelButton(text = L10n.t("ANNULLA"), enabled = true, onClick = onCancelDelete)
            PanelButton(text = L10n.t("ELIMINA"), enabled = enabled, highlighted = true, onClick = onDelete)
        } else {
            if (!region.isComplete && onResume != null) {
                PanelButton(text = L10n.t("RIPRENDI"), enabled = enabled, highlighted = true, onClick = onResume)
            }
            Spacer(modifier = Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(HudStyle.ChipShape)
                    .border(1.dp, HudStyle.SubtleBorder, HudStyle.ChipShape)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onAskDelete)
                    .semantics { contentDescription = L10n.t("Rimuovi area scaricata") },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "X",
                    color = HudStyle.Muted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = ViceSans,
                )
            }
        }
    }
}

/** Small square-cornered action inside the panel. */
@Composable
private fun PanelButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
    highlighted: Boolean = false,
) {
    val filled = highlighted && enabled
    Box(
        modifier = Modifier
            .padding(start = 6.dp)
            .height(40.dp)
            .clip(HudStyle.ChipShape)
            .background(if (filled) HudStyle.Pink else HudStyle.SurfaceSecondary)
            .border(1.dp, HudStyle.SubtleBorder, HudStyle.ChipShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = when {
                filled -> HudInk
                enabled -> HudStyle.Text
                else -> HudStyle.Muted
            },
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = ViceSans,
            maxLines = 1,
        )
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> L10n.f("{0} GB", String.format(L10n.locale, "%.1f", bytes / 1_000_000_000f))
    bytes >= 1_000_000L -> L10n.f("{0} MB", String.format(L10n.locale, "%.1f", bytes / 1_000_000f))
    else -> L10n.f("{0} KB", String.format(L10n.locale, "%.0f", bytes / 1_000f))
}
