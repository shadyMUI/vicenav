package com.vicemaps.vicenav.ui.components

import com.vicemaps.vicenav.i18n.L10n
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vicemaps.vicenav.navigation.ItalianManeuverFormatter
import com.vicemaps.vicenav.routing.TravelMode
import com.vicemaps.vicenav.routing.model.LaneInfo
import com.vicemaps.vicenav.routing.model.RouteStep
import com.vicemaps.vicenav.ui.drive.NavigationUiState
import com.vicemaps.vicenav.ui.theme.ViceSans
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/**
 * Top Turn-by-Turn maneuver banner (GTA 6 flat dark aesthetic with 4 dp pink left stripe):
 * - Left: crisp vector maneuver icon (36 dp)
 * - Right: rounded distance to next turn (26 sp ExtraBold) + Italian road/instruction (15 sp)
 * - Optional integrated Lane Guidance strip when >= 2 lanes are reported by OSRM
 * - Optional discreet rerouting progress micro-strip
 * - Optional compact "Poi:" sub-banner underneath when the following maneuver is < 250 m away
 */
@Composable
fun TurnByTurnBanner(
    navigating: NavigationUiState.Navigating,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(HudStyle.PanelShape)
                .background(HudStyle.SurfacePanel)
                .border(1.dp, HudStyle.SubtleBorder, HudStyle.PanelShape)
                .drawBehind {
                    drawRect(color = HudStyle.Pink, size = size.copy(width = 4.dp.toPx()))
                }
                .blockTouches(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) {}
                    .padding(start = 12.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(60.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ManeuverIcon(
                        step = navigating.currentStep,
                        size = 36.dp,
                        tint = Color.White,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = ItalianManeuverFormatter.formatBannerDistance(
                                navigating.distanceToNextManeuverMeters,
                            ),
                            color = HudStyle.Text,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = ViceSans,
                            maxLines = 1,
                        )
                        if (navigating.currentStep.exitCode.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .clip(HudStyle.ChipShape)
                                    .background(HudStyle.Pink)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = L10n.f("USCITA {0}", navigating.currentStep.exitCode),
                                    color = HudStyle.SelectedText,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = ViceSans,
                                    letterSpacing = 0.5.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    Text(
                        text = ItalianManeuverFormatter.formatBannerInstruction(navigating.currentStep),
                        color = Color(0xFFE5E9F0),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = ViceSans,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 19.sp,
                    )
                    val extraLine = ItalianManeuverFormatter.formatTransitSubtext(navigating.currentStep)
                        ?: navigating.currentStep.destinationSign.trim().takeIf { it.isNotEmpty() }
                    if (extraLine != null) {
                        Text(
                            text = extraLine,
                            color = HudStyle.Pink,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = ViceSans,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (navigating.lanes.size >= 2) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(HudStyle.SubtleBorder),
                )
                LaneGuidanceStrip(
                    lanes = navigating.lanes,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }

            if (navigating.isRerouting) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(HudStyle.SubtleBorder),
                )
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = L10n.t("Ricalcolo percorso..."),
                        color = HudStyle.Muted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = ViceSans,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                    )
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = HudStyle.Pink,
                        trackColor = Color.Transparent,
                    )
                }
            }
        }

        val following = navigating.nextStep
        if (navigating.showNextHint && following != null) {
            Spacer(modifier = Modifier.height(4.dp))
            NextManeuverSubBanner(step = following)
        }
    }
}

@Composable
private fun NextManeuverSubBanner(
    step: RouteStep,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(HudStyle.PanelShape)
            .background(HudStyle.SurfaceSubBanner)
            .border(1.dp, HudStyle.SubtleBorder, HudStyle.PanelShape)
            .blockTouches()
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = L10n.t("Poi"),
            color = HudStyle.Muted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = ViceSans,
        )
        ManeuverIcon(step = step, size = 16.dp, tint = Color.White)
        Text(
            text = ItalianManeuverFormatter.formatNextHint(step),
            color = HudStyle.Text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = ViceSans,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LaneGuidanceStrip(
    lanes: List<LaneInfo>,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.clearAndSetSemantics { contentDescription = laneGuidanceDescription(lanes) },
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        lanes.forEach { lane ->
            val indications = lane.indications
                .map { it.lowercase(Locale.ROOT) }
                .ifEmpty { listOf("straight") }
                .distinct()
            val primaryColor = if (lane.valid) Color.White else HudStyle.LaneMuted
            val secondaryColor = if (lane.valid) Color.White.copy(alpha = 0.55f) else HudStyle.LaneMuted.copy(alpha = 0.55f)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Canvas(modifier = Modifier.size(22.dp)) {
                    if (indications.size > 1) {
                        indications.drop(1).forEach { indication ->
                            drawLaneArrow(indication, secondaryColor)
                        }
                    }
                    drawLaneArrow(indications.first(), primaryColor)
                }
                if (lane.valid) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Box(
                        modifier = Modifier
                            .width(12.dp)
                            .height(2.dp)
                            .background(HudStyle.Pink),
                    )
                }
            }
        }
    }
}

/**
 * Crisp Canvas-drawn vector icon for every OSRM maneuver type/modifier.
 * Roundabouts draw a ring + exit arm with the exit number centered inside.
 */
@Composable
fun ManeuverIcon(
    step: RouteStep,
    size: Dp,
    tint: Color = Color.White,
    modifier: Modifier = Modifier,
) {
    val type = step.maneuverType.lowercase(Locale.ROOT)
    val modifierStr = step.maneuverModifier?.lowercase(Locale.ROOT)
    val isRoundabout = type == "roundabout" || type == "rotary" || type == "roundabout turn"

    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.matchParentSize()) {
            when {
                type == "arrive" || type == "waypoint" -> drawArriveFlag(tint)
                type == "transit" -> drawTravelModeGlyph(TravelMode.TRANSIT, tint)
                type == "walk" -> drawTravelModeGlyph(TravelMode.FOOT, tint)
                isRoundabout -> drawRoundaboutIcon(tint)
                type == "fork" || type == "off ramp" || type == "on ramp" || type == "merge" ->
                    drawForkArrow(modifierStr, tint)
                else -> drawDirectionalArrow(modifierStr, tint)
            }
        }
        if (isRoundabout && step.roundaboutExit != null && step.roundaboutExit > 0 && size >= 24.dp) {
            Text(
                text = step.roundaboutExit.toString(),
                color = tint,
                fontSize = with(LocalDensity.current) { (size * 0.36f).toSp() },
                fontWeight = FontWeight.ExtraBold,
                fontFamily = ViceSans,
                // The instruction text already names the exit.
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
    }
}

private fun DrawScope.drawDirectionalArrow(modifier: String?, color: Color) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.13f
    val style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)

    when (modifier) {
        "uturn" -> {
            val path = Path().apply {
                moveTo(w * 0.68f, h * 0.85f)
                lineTo(w * 0.68f, h * 0.36f)
                arcTo(
                    rect = Rect(w * 0.28f, h * 0.16f, w * 0.68f, h * 0.56f),
                    startAngleDegrees = 0f,
                    sweepAngleDegrees = -180f,
                    forceMoveTo = false,
                )
                lineTo(w * 0.28f, h * 0.72f)
            }
            drawPath(path, color, style = style)
            drawArrowHead(Offset(w * 0.28f, h * 0.76f), angleDeg = 90f, headSize = w * 0.22f, color = color, stroke = stroke)
        }
        "right" -> {
            val path = Path().apply {
                moveTo(w * 0.32f, h * 0.86f)
                lineTo(w * 0.32f, h * 0.40f)
                lineTo(w * 0.78f, h * 0.40f)
            }
            drawPath(path, color, style = style)
            drawArrowHead(Offset(w * 0.82f, h * 0.40f), angleDeg = 0f, headSize = w * 0.23f, color = color, stroke = stroke)
        }
        "left" -> {
            val path = Path().apply {
                moveTo(w * 0.68f, h * 0.86f)
                lineTo(w * 0.68f, h * 0.40f)
                lineTo(w * 0.22f, h * 0.40f)
            }
            drawPath(path, color, style = style)
            drawArrowHead(Offset(w * 0.18f, h * 0.40f), angleDeg = 180f, headSize = w * 0.23f, color = color, stroke = stroke)
        }
        "slight right" -> {
            val path = Path().apply {
                moveTo(w * 0.36f, h * 0.86f)
                lineTo(w * 0.36f, h * 0.52f)
                lineTo(w * 0.72f, h * 0.20f)
            }
            drawPath(path, color, style = style)
            drawArrowHead(Offset(w * 0.75f, h * 0.18f), angleDeg = -42f, headSize = w * 0.22f, color = color, stroke = stroke)
        }
        "slight left" -> {
            val path = Path().apply {
                moveTo(w * 0.64f, h * 0.86f)
                lineTo(w * 0.64f, h * 0.52f)
                lineTo(w * 0.28f, h * 0.20f)
            }
            drawPath(path, color, style = style)
            drawArrowHead(Offset(w * 0.25f, h * 0.18f), angleDeg = -138f, headSize = w * 0.22f, color = color, stroke = stroke)
        }
        "sharp right" -> {
            val path = Path().apply {
                moveTo(w * 0.32f, h * 0.86f)
                lineTo(w * 0.32f, h * 0.28f)
                lineTo(w * 0.74f, h * 0.66f)
            }
            drawPath(path, color, style = style)
            drawArrowHead(Offset(w * 0.77f, h * 0.69f), angleDeg = 42f, headSize = w * 0.22f, color = color, stroke = stroke)
        }
        "sharp left" -> {
            val path = Path().apply {
                moveTo(w * 0.68f, h * 0.86f)
                lineTo(w * 0.68f, h * 0.28f)
                lineTo(w * 0.26f, h * 0.66f)
            }
            drawPath(path, color, style = style)
            drawArrowHead(Offset(w * 0.23f, h * 0.69f), angleDeg = 138f, headSize = w * 0.22f, color = color, stroke = stroke)
        }
        else -> {
            drawLine(color, Offset(w * 0.5f, h * 0.86f), Offset(w * 0.5f, h * 0.20f), stroke, StrokeCap.Round)
            drawArrowHead(Offset(w * 0.5f, h * 0.16f), angleDeg = -90f, headSize = w * 0.24f, color = color, stroke = stroke)
        }
    }
}

private fun DrawScope.drawForkArrow(modifier: String?, color: Color) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.12f
    val muted = color.copy(alpha = 0.32f)
    val style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val goLeft = modifier == "left" || modifier == "slight left" || modifier == "sharp left"

    // Stem
    drawLine(color, Offset(w * 0.5f, h * 0.86f), Offset(w * 0.5f, h * 0.52f), stroke, StrokeCap.Round)
    // Secondary branch
    if (goLeft) {
        drawLine(muted, Offset(w * 0.5f, h * 0.52f), Offset(w * 0.78f, h * 0.22f), stroke, StrokeCap.Round)
        val active = Path().apply {
            moveTo(w * 0.5f, h * 0.52f)
            lineTo(w * 0.22f, h * 0.22f)
        }
        drawPath(active, color, style = style)
        drawArrowHead(Offset(w * 0.20f, h * 0.20f), angleDeg = -135f, headSize = w * 0.20f, color = color, stroke = stroke)
    } else {
        drawLine(muted, Offset(w * 0.5f, h * 0.52f), Offset(w * 0.22f, h * 0.22f), stroke, StrokeCap.Round)
        val active = Path().apply {
            moveTo(w * 0.5f, h * 0.52f)
            lineTo(w * 0.78f, h * 0.22f)
        }
        drawPath(active, color, style = style)
        drawArrowHead(Offset(w * 0.80f, h * 0.20f), angleDeg = -45f, headSize = w * 0.20f, color = color, stroke = stroke)
    }
}

private fun DrawScope.drawRoundaboutIcon(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.10f
    val radius = w * 0.26f
    val ringCenter = Offset(w * 0.5f, h * 0.50f)

    drawCircle(color = color, radius = radius, center = ringCenter, style = Stroke(width = stroke))
    // Entry stem
    drawLine(
        color = color.copy(alpha = 0.65f),
        start = Offset(w * 0.5f, h * 0.90f),
        end = Offset(w * 0.5f, ringCenter.y + radius),
        strokeWidth = stroke,
        cap = StrokeCap.Round,
    )
    // Top-right exit arrow
    val exitStart = Offset(ringCenter.x + radius * 0.70f, ringCenter.y - radius * 0.70f)
    val exitEnd = Offset(w * 0.86f, h * 0.14f)
    drawLine(color, exitStart, exitEnd, stroke, StrokeCap.Round)
    drawArrowHead(exitEnd, angleDeg = -45f, headSize = w * 0.18f, color = color, stroke = stroke)
}

private fun DrawScope.drawArriveFlag(color: Color) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.11f
    // Flag pole
    drawLine(color, Offset(w * 0.28f, h * 0.86f), Offset(w * 0.28f, h * 0.16f), stroke, StrokeCap.Round)
    // Crisp pennant in pink accent
    val pennant = Path().apply {
        moveTo(w * 0.30f, h * 0.18f)
        lineTo(w * 0.82f, h * 0.34f)
        lineTo(w * 0.30f, h * 0.52f)
        close()
    }
    drawPath(pennant, HudStyle.Pink)
}

private fun DrawScope.drawLaneArrow(indication: String, color: Color) {
    val modifier = when {
        indication.contains("uturn") -> "uturn"
        indication.contains("sharp right") -> "sharp right"
        indication.contains("slight right") -> "slight right"
        indication.contains("right") -> "right"
        indication.contains("sharp left") -> "sharp left"
        indication.contains("slight left") -> "slight left"
        indication.contains("left") -> "left"
        else -> "straight"
    }
    drawDirectionalArrow(modifier, color)
}

private fun DrawScope.drawArrowHead(
    tip: Offset,
    angleDeg: Float,
    headSize: Float,
    color: Color,
    stroke: Float,
) {
    val rad = Math.toRadians(angleDeg.toDouble())
    val leftAngle = rad + Math.toRadians(140.0)
    val rightAngle = rad - Math.toRadians(140.0)
    val p1 = Offset(
        tip.x + (cos(leftAngle) * headSize).toFloat(),
        tip.y + (sin(leftAngle) * headSize).toFloat(),
    )
    val p2 = Offset(
        tip.x + (cos(rightAngle) * headSize).toFloat(),
        tip.y + (sin(rightAngle) * headSize).toFloat(),
    )
    drawLine(color, p1, tip, stroke, StrokeCap.Round)
    drawLine(color, p2, tip, stroke, StrokeCap.Round)
}
