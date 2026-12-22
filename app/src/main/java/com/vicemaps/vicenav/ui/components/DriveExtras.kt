package com.vicemaps.vicenav.ui.components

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vicemaps.vicenav.navigation.SpeedCameraAlert
import com.vicemaps.vicenav.routing.ElevationProfile
import com.vicemaps.vicenav.routing.WeatherForecast
import com.vicemaps.vicenav.routing.WeatherKind
import com.vicemaps.vicenav.search.OpeningHours
import com.vicemaps.vicenav.trips.TripHistory
import com.vicemaps.vicenav.trips.TripRecord
import com.vicemaps.vicenav.ui.theme.ViceSans
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

// region Search: opening hours

/** "Aperto · chiude alle 23:00" in pink, "Chiuso · apre alle 19:00" in grey; nothing when unknown. */
@Composable
fun OpenStatusLabel(openingHours: String?, modifier: Modifier = Modifier) {
    val status = OpeningHours.statusAt(openingHours, LocalDateTime.now()) ?: return
    Text(
        text = status.label,
        color = if (status.isOpen) HudStyle.Pink else HudStyle.Muted,
        fontSize = 12.sp,
        fontWeight = if (status.isOpen) FontWeight.Bold else FontWeight.Normal,
        fontFamily = ViceSans,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/** Filter chip in the results header, same look as "Più vicini". */
@Composable
fun HudToggleChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .toggleable(value = selected, role = Role.Switch, onValueChange = { onClick() })
            .chipTouchTarget(30.dp)
            .clip(HudStyle.ChipShape)
            .background(if (selected) HudStyle.SelectedFill else HudStyle.SurfaceSecondary)
            .border(1.dp, if (selected) HudStyle.Pink else HudStyle.SubtleBorder, HudStyle.ChipShape)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = if (selected) HudStyle.SelectedText else HudStyle.Text,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = ViceSans,
            maxLines = 1,
        )
    }
}

// endregion

// region Guidance alerts

/** Speed camera ahead: pink-bordered dark plate with camera glyph, distance and the enforced limit. */
@Composable
fun SpeedCameraBadge(alert: SpeedCameraAlert, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(HudStyle.PanelShape)
            .background(HudStyle.SurfacePanel)
            .border(1.dp, HudStyle.Pink, HudStyle.PanelShape)
            .clearAndSetSemantics { contentDescription = speedCameraDescription(alert) }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(modifier = Modifier.size(22.dp)) { drawSpeedCameraGlyph(HudStyle.Pink) }
        Spacer(modifier = Modifier.width(8.dp))
        Column {
            HudLabel(text = L10n.t("Autovelox"), color = HudStyle.Pink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(
                text = formatDistance(alert.distanceMeters),
                color = HudStyle.Text,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = ViceSans,
                maxLines = 1,
            )
        }
        alert.limitKmh?.let { limit ->
            Spacer(modifier = Modifier.width(8.dp))
            SpeedLimitSign(limitKmh = limit)
        }
    }
}

/** Near the destination by car: "P PARCHEGGI VICINI". */
@Composable
fun ParkingSuggestionChip(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .heightIn(min = MinTouchTarget)
            .clip(HudStyle.PanelShape)
            .background(HudStyle.SurfacePanel)
            .border(1.dp, HudStyle.SubtleBorder, HudStyle.PanelShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = L10n.t("Cerca parcheggi vicino alla destinazione") }
            .padding(start = 8.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .background(HudStyle.Pink),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = "P", color = HudInk, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, fontFamily = ViceSans)
        }
        Spacer(modifier = Modifier.width(8.dp))
        HudLabel(text = L10n.t("Parcheggi vicini"), color = HudStyle.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

/** Faster route found while driving: saving, then "NO" and the pink "USA". */
@Composable
fun FasterRouteCard(
    savingSeconds: Int,
    newDurationSeconds: Double,
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HudPanel(
        modifier = modifier.fillMaxWidth(),
        topAccent = true,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                HudLabel(text = L10n.t("Percorso più veloce"), color = HudStyle.Pink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = "−${(savingSeconds / 60.0).roundToInt().coerceAtLeast(1)} min  •  ${formatTravelTime(newDurationSeconds)}",
                    color = HudStyle.Text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = ViceSans,
                    maxLines = 1,
                )
            }
            Box(
                modifier = Modifier
                    .heightIn(min = MinTouchTarget)
                    .clip(HudStyle.PanelShape)
                    .background(HudStyle.SurfaceSecondary)
                    .border(1.dp, HudStyle.SubtleBorder, HudStyle.PanelShape)
                    .clickable(role = Role.Button, onClick = onDismiss)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = L10n.t("NO"), color = HudStyle.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = ViceSans)
            }
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .heightIn(min = MinTouchTarget)
                    .clip(HudStyle.PanelShape)
                    .background(HudStyle.Pink)
                    .clickable(role = Role.Button, onClick = onAccept)
                    .semantics { contentDescription = L10n.t("Usa il percorso più veloce") }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = L10n.t("USA"), color = HudInk, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, fontFamily = ViceSans)
            }
        }
    }
}

/** Small tag shown when the route was computed on the phone without network. */
@Composable
fun OfflineRouteTag(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(HudStyle.ChipShape)
            .background(HudStyle.SurfaceSecondary)
            .border(1.dp, HudStyle.SubtleBorder, HudStyle.ChipShape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(6.dp).background(HudStyle.Pink))
        Spacer(modifier = Modifier.width(6.dp))
        HudLabel(text = L10n.t("Offline · percorso approssimato"), color = HudStyle.Muted, fontSize = 11.sp)
    }
}

// endregion

// region Route preview: weather and elevation

/** Weather at the destination on arrival: glyph + "14° · Pioggia 70%". */
@Composable
fun WeatherChip(forecast: WeatherForecast, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .heightIn(min = 30.dp)
            .clip(HudStyle.ChipShape)
            .background(HudStyle.SurfaceSecondary)
            .border(1.dp, HudStyle.SubtleBorder, HudStyle.ChipShape)
            .clearAndSetSemantics { contentDescription = L10n.f("Meteo all'arrivo: {0}", forecast.label) }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(modifier = Modifier.size(16.dp)) { drawWeatherGlyph(forecast.kind, HudStyle.Text) }
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = L10n.f("Arrivo  {0}", forecast.label),
            color = HudStyle.Text,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = ViceSans,
            maxLines = 1,
        )
    }
}

/** Climb summary with a pink height profile line, for walking and cycling routes. */
@Composable
fun ElevationSummary(profile: ElevationProfile, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(HudStyle.ChipShape)
            .background(HudStyle.SurfaceSecondary)
            .border(1.dp, HudStyle.SubtleBorder, HudStyle.ChipShape)
            .clearAndSetSemantics {
                contentDescription = L10n.f(
                    "Salita {0} metri, discesa {1} metri, quota da {2} a {3} metri",
                    profile.ascentMeters.roundToInt(),
                    profile.descentMeters.roundToInt(),
                    profile.minMeters.roundToInt(),
                    profile.maxMeters.roundToInt(),
                )
            }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(
                text = "↗ ${profile.ascentMeters.roundToInt()} m   ↘ ${profile.descentMeters.roundToInt()} m",
                color = HudStyle.Text,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = ViceSans,
                maxLines = 1,
            )
            Text(
                text = L10n.f("Quota {0}–{1} m", profile.minMeters.roundToInt(), profile.maxMeters.roundToInt()),
                color = HudStyle.Muted,
                fontSize = 11.sp,
                fontFamily = ViceSans,
                maxLines = 1,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(30.dp),
        ) { drawElevationProfile(profile) }
    }
}

private fun DrawScope.drawElevationProfile(profile: ElevationProfile) {
    val samples = profile.samples
    if (samples.size < 2) return
    val range = (profile.maxMeters - profile.minMeters).coerceAtLeast(10.0)
    val line = Path()
    val fill = Path()
    samples.forEachIndexed { i, value ->
        val x = size.width * i / (samples.size - 1)
        val y = size.height - ((value - profile.minMeters) / range * (size.height - 2f)).toFloat() - 1f
        if (i == 0) {
            line.moveTo(x, y)
            fill.moveTo(x, size.height)
            fill.lineTo(x, y)
        } else {
            line.lineTo(x, y)
            fill.lineTo(x, y)
        }
    }
    fill.lineTo(size.width, size.height)
    fill.close()
    drawPath(fill, HudStyle.Pink.copy(alpha = 0.18f))
    drawPath(line, HudStyle.Pink, style = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round, cap = StrokeCap.Round))
}

// endregion

// region Trip history

/** Full-screen trip history: totals, then trips grouped by day (newest first). */
@Composable
fun TripHistoryScreen(
    trips: List<TripRecord>,
    onClose: () -> Unit,
    onClear: () -> Unit,
    onDelete: (String) -> Unit,
    onNavigate: (TripRecord) -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmClear by remember { mutableStateOf(false) }
    var openTripId by remember { mutableStateOf<String?>(null) }
    val totals = TripHistory.totals(trips)
    val zone = ZoneId.systemDefault()
    val dayFormat = DateTimeFormatter.ofPattern("EEE d MMM", L10n.locale)
    val timeFormat = DateTimeFormatter.ofPattern("HH:mm", L10n.locale)
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0B0D12))
            .blockTouches()
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(MinTouchTarget)
                    .clip(HudStyle.PanelShape)
                    .background(HudStyle.SurfacePanel)
                    .border(1.dp, HudStyle.SubtleBorder, HudStyle.PanelShape)
                    .clickable(role = Role.Button, onClick = onClose)
                    .semantics { contentDescription = L10n.t("Chiudi cronologia") },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(20.dp)) { drawBackArrowGlyph(HudStyle.Text) }
            }
            Spacer(modifier = Modifier.width(12.dp))
            HudLabel(text = L10n.t("Cronologia viaggi"), fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (trips.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .clickable(role = Role.Button) {
                            if (confirmClear) onClear()
                            confirmClear = !confirmClear
                        }
                        .chipTouchTarget(34.dp)
                        .clip(HudStyle.ChipShape)
                        .background(HudStyle.SurfaceSecondary)
                        .border(1.dp, HudStyle.SubtleBorder, HudStyle.ChipShape)
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    HudLabel(
                        text = if (confirmClear) L10n.t("Conferma: cancella tutto") else L10n.t("Cancella"),
                        color = if (confirmClear) HudStyle.DangerRed else HudStyle.Muted,
                        fontSize = 12.sp,
                    )
                }
            }
        }
        Box(modifier = Modifier.fillMaxWidth().height(2.dp).background(HudStyle.Pink))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TripStat(L10n.t("Km totali"), String.format(L10n.locale, "%.1f", totals.distanceMeters / 1000.0), Modifier.weight(1f))
            TripStat(L10n.t("Viaggi"), totals.trips.toString(), Modifier.weight(1f))
            TripStat(
                L10n.t("Tempo"),
                if (totals.durationSeconds == 0L) "0 min" else formatTravelTime(totals.durationSeconds.toDouble()),
                Modifier.weight(1f),
            )
            TripStat(L10n.t("Luoghi"), totals.places.toString(), Modifier.weight(1f))
        }
        if (trips.isEmpty()) {
            Text(
                text = L10n.t("Nessun viaggio ancora. I viaggi con navigazione vengono salvati qui, solo sul telefono."),
                color = HudStyle.Muted,
                fontSize = 14.sp,
                fontFamily = ViceSans,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
            return@Column
        }
        val grouped = trips.groupBy { Instant.ofEpochMilli(it.startedAtMillis).atZone(zone).toLocalDate() }
        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
            grouped.forEach { (day, dayTrips) ->
                item(key = "day-$day") {
                    HudLabel(
                        text = day.format(dayFormat),
                        color = HudStyle.Muted,
                        fontSize = 12.sp,
                        letterSpacing = 0.8.sp,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                    )
                }
                items(dayTrips, key = { it.id }) { trip ->
                    TripRow(
                        trip = trip,
                        time = Instant.ofEpochMilli(trip.startedAtMillis).atZone(zone).format(timeFormat),
                        endTime = Instant.ofEpochMilli(trip.endedAtMillis).atZone(zone).format(timeFormat),
                        expanded = openTripId == trip.id,
                        onToggle = { openTripId = if (openTripId == trip.id) null else trip.id },
                        onDelete = { onDelete(trip.id) },
                        onNavigate = { onNavigate(trip) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TripRow(
    trip: TripRecord,
    time: String,
    endTime: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    onNavigate: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp)
            .clip(HudStyle.PanelShape)
            .background(HudStyle.SurfacePanel)
            .border(1.dp, HudStyle.SubtleBorder, HudStyle.PanelShape)
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = if (expanded) L10n.t("Dettagli aperti") else L10n.t("Dettagli chiusi") },
    ) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(modifier = Modifier.size(18.dp)) { drawTravelModeGlyph(trip.mode, if (trip.arrived) HudStyle.Pink else HudStyle.Muted) }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = trip.destinationTitle,
                color = HudStyle.Text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = ViceSans,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val tags = listOfNotNull(L10n.t("interrotto").takeIf { !trip.arrived }, "SIM".takeIf { trip.simulated })
            Text(
                text = buildString {
                    append(time)
                    append("  •  ")
                    append(formatDistance(trip.distanceMeters))
                    append("  •  ")
                    append(formatTravelTime(trip.durationSeconds.toDouble()))
                    append("  •  ${trip.averageSpeedKmh.roundToInt()} km/h")
                    if (tags.isNotEmpty()) append("  •  ${tags.joinToString(" ")}")
                },
                color = HudStyle.Muted,
                fontSize = 12.sp,
                fontFamily = ViceSans,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (expanded) {
        Column(
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TripStat(L10n.t("Fine"), endTime, Modifier.weight(1f))
                TripStat(L10n.t("Media"), "${trip.averageSpeedKmh.roundToInt()} km/h", Modifier.weight(1f))
                TripStat(L10n.t("Massima"), "${trip.maxSpeedKmh.roundToInt()} km/h", Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HudActionButton(L10n.t("Elimina"), onDelete, Modifier.weight(1f), danger = true)
                HudActionButton(L10n.t("Torna qui"), onNavigate, Modifier.weight(1f), primary = true)
            }
        }
    }
    }
}

// endregion

// region Glyphs

/** Speed camera: box body with a round lens and a short mount. */
internal fun DrawScope.drawSpeedCameraGlyph(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = Stroke(width = w * 0.09f, join = StrokeJoin.Round)
    drawRect(color, topLeft = Offset(w * 0.08f, h * 0.22f), size = Size(w * 0.68f, h * 0.44f), style = stroke)
    drawCircle(color, radius = w * 0.12f, center = Offset(w * 0.42f, h * 0.44f), style = Stroke(width = w * 0.08f))
    val lens = Path().apply {
        moveTo(w * 0.76f, h * 0.32f)
        lineTo(w * 0.95f, h * 0.24f)
        lineTo(w * 0.95f, h * 0.64f)
        lineTo(w * 0.76f, h * 0.56f)
        close()
    }
    drawPath(lens, color)
    drawLine(color, Offset(w * 0.3f, h * 0.66f), Offset(w * 0.3f, h * 0.9f), strokeWidth = w * 0.09f)
    drawLine(color, Offset(w * 0.14f, h * 0.9f), Offset(w * 0.46f, h * 0.9f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
}

internal fun DrawScope.drawWeatherGlyph(kind: WeatherKind, color: Color) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.1f
    fun cloud(top: Float) {
        drawCircle(color, radius = w * 0.2f, center = Offset(w * 0.36f, top + h * 0.22f))
        drawCircle(color, radius = w * 0.26f, center = Offset(w * 0.6f, top + h * 0.17f))
        drawRect(color, topLeft = Offset(w * 0.16f, top + h * 0.22f), size = Size(w * 0.7f, h * 0.2f))
    }
    when (kind) {
        WeatherKind.CLEAR -> {
            drawCircle(color, radius = w * 0.22f, center = center)
            for (k in 0 until 8) {
                val angle = Math.toRadians(k * 45.0)
                val inner = w * 0.33f
                val outer = w * 0.47f
                drawLine(
                    color,
                    Offset(center.x + (inner * Math.cos(angle)).toFloat(), center.y + (inner * Math.sin(angle)).toFloat()),
                    Offset(center.x + (outer * Math.cos(angle)).toFloat(), center.y + (outer * Math.sin(angle)).toFloat()),
                    strokeWidth = stroke * 0.8f,
                    cap = StrokeCap.Round,
                )
            }
        }
        WeatherKind.PARTLY_CLOUDY -> {
            drawCircle(color, radius = w * 0.18f, center = Offset(w * 0.32f, h * 0.32f), style = Stroke(width = stroke))
            cloud(h * 0.3f)
        }
        WeatherKind.CLOUDY -> cloud(h * 0.2f)
        WeatherKind.FOG -> for (k in 0 until 3) {
            val y = h * (0.3f + k * 0.2f)
            drawLine(color, Offset(w * 0.1f, y), Offset(w * 0.9f, y), strokeWidth = stroke, cap = StrokeCap.Round)
        }
        WeatherKind.RAIN -> {
            cloud(h * 0.05f)
            for (k in 0 until 3) {
                val x = w * (0.3f + k * 0.2f)
                drawLine(color, Offset(x, h * 0.62f), Offset(x - w * 0.08f, h * 0.92f), strokeWidth = stroke * 0.8f, cap = StrokeCap.Round)
            }
        }
        WeatherKind.SNOW -> {
            cloud(h * 0.05f)
            for (k in 0 until 3) drawCircle(color, radius = w * 0.06f, center = Offset(w * (0.3f + k * 0.2f), h * (0.72f + (k % 2) * 0.14f)))
        }
        WeatherKind.STORM -> {
            cloud(h * 0.02f)
            val bolt = Path().apply {
                moveTo(w * 0.52f, h * 0.52f)
                lineTo(w * 0.36f, h * 0.76f)
                lineTo(w * 0.5f, h * 0.76f)
                lineTo(w * 0.4f, h * 0.98f)
                lineTo(w * 0.66f, h * 0.68f)
                lineTo(w * 0.52f, h * 0.68f)
                close()
            }
            drawPath(bolt, HudStyle.Pink)
        }
    }
}

// endregion
