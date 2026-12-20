package com.vicemaps.vicenav.ui.offline

import com.vicemaps.vicenav.i18n.L10n
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.map.MapController
import com.vicemaps.vicenav.offline.OfflineMapDownloader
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
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow

/**
 * Offline maps manager: a pannable map with a fixed radius circle at the center; drag the map
 * onto the area to keep, pick the radius and press "SCARICA AREA". Downloaded tiles stay in the
 * local cache and are served by the loopback proxy with no network.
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
) {
    val palette = LocalVicePalette.current
    val controller = remember {
        MapController().apply {
            onUserGesture()
            syncCamera(initialCenter.lat, initialCenter.lon, 13.0, 0.0, 0.0)
        }
    }
    val camera by controller.camera.collectAsStateWithLifecycle()
    val centerPoint = GeoPoint(camera.lat, camera.lon)
    val radius = offline.radiusKm
    val estimateTiles = OfflineMapDownloader.estimateTileCount(centerPoint, radius.toDouble())
    val estimateMb = OfflineMapDownloader.estimateBytes(centerPoint, radius.toDouble()) / 1_000_000f

    Box(modifier = modifier.fillMaxSize().background(palette.background)) {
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
        )

        // Fixed radius circle drawn at the map center (the area that will be downloaded).
        Canvas(modifier = Modifier.fillMaxSize()) {
            val metersPerPixel = 156543.03392 * cos(Math.toRadians(camera.lat)) /
                2.0.pow(camera.zoom)
            val maxRadius = min(size.width, size.height) * 0.42f
            val radiusPx = ((radius * 1000.0) / metersPerPixel).toFloat().coerceIn(24f, maxRadius)
            val center = Offset(size.width / 2f, size.height / 2f)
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
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .fillMaxWidth()
                .widthIn(max = 520.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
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
                    enabled = !offline.downloading,
                    valueRange = OfflineMapDownloader.MIN_RADIUS_KM..OfflineMapDownloader.MAX_RADIUS_KM,
                    steps = (OfflineMapDownloader.MAX_RADIUS_KM - OfflineMapDownloader.MIN_RADIUS_KM).toInt() - 1,
                    colors = SliderDefaults.colors(
                        thumbColor = HudStyle.Pink,
                        activeTrackColor = HudStyle.Pink,
                        inactiveTrackColor = HudStyle.SubtleBorder,
                    ),
                )
                Text(
                    text = "≈ $estimateTiles tile • ≈ ${String.format(L10n.locale, "%.0f", estimateMb)} MB  •  " +
                        String.format(Locale.US, "%.4f, %.4f", centerPoint.lat, centerPoint.lon),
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
                    LinearProgressIndicator(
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
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(HudStyle.PanelShape)
                        .background(if (offline.downloading) HudStyle.SurfaceSecondary else HudStyle.Pink)
                        .clickable(enabled = !offline.downloading, role = Role.Button) {
                            onDownload(centerPoint)
                        }
                        .semantics { contentDescription = L10n.t("Scarica area offline") },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (offline.downloading) L10n.t("SCARICAMENTO...") else L10n.t("SCARICA AREA"),
                        color = if (offline.downloading) HudStyle.Muted else HudInk,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = ViceSans,
                    )
                }
                if (offline.regions.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    HudLabel(
                        text = L10n.t("Aree scaricate"),
                        color = HudStyle.Muted,
                        fontSize = 12.sp,
                        letterSpacing = 0.8.sp,
                    )
                    offline.regions.take(4).forEach { region ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = L10n.f("Raggio {0} km • {1} tile • ", region.radiusKm.toInt(), region.tiles) +
                                        formatSize(region.bytes),
                                    color = HudStyle.Text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = ViceSans,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = String.format(Locale.US, "%.4f, %.4f", region.lat, region.lon),
                                    color = HudStyle.Muted,
                                    fontSize = 11.sp,
                                    fontFamily = ViceSans,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(HudStyle.ChipShape)
                                    .border(1.dp, HudStyle.SubtleBorder, HudStyle.ChipShape)
                                    .clickable(role = Role.Button) { onDeleteRegion(region.id) }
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

private fun formatSize(bytes: Long): String = when {
    bytes >= 1_000_000L -> String.format(L10n.locale, "%.1f MB", bytes / 1_000_000f)
    else -> String.format(L10n.locale, "%.0f KB", bytes / 1_000f)
}
