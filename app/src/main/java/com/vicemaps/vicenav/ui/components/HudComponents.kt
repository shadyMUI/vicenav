package com.vicemaps.vicenav.ui.components

import com.vicemaps.vicenav.i18n.L10n
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vicemaps.vicenav.config.ThemeMode
import com.vicemaps.vicenav.config.VoiceGuidanceMode
import com.vicemaps.vicenav.ui.theme.ViceCondensed
import com.vicemaps.vicenav.ui.theme.ViceSans

/** Near-black used by map badges (north badge, cursor, text outlines). */
val HudInk = Color(0xFF0B0C0E)

/**
 * GTA 6-inspired flat HUD tokens:
 * high-contrast dark panels over both Day and Night maps, crisp low-radius corners,
 * zero neon glow, single pink accent reserved for route, destination, thin accents and "AVVIA".
 */
object HudStyle {
    val Pink = Color(0xFFFF4D9E)
    val DangerRed = Color(0xFFE53935)
    val DangerFill = Color(0xFF2D191D)

    /** #12151C @ 92% */
    val SurfacePanel = Color(0xEB12151C)

    /** #1B202B @ 90% */
    val SurfaceSecondary = Color(0xE61B202B)

    /** #181C26 @ 92% (sub-banner "Poi:") */
    val SurfaceSubBanner = Color(0xEB181C26)

    /** #FFFFFF @ 12% */
    val SubtleBorder = Color(0x1FFFFFFF)

    val SelectedFill = Color(0xFFFFFFFF)
    val SelectedText = Color(0xFF0B0C0E)
    val Text = Color(0xFFFFFFFF)
    val Muted = Color(0xFFB5BCC9)
    val LaneMuted = Color(0xFF525A69)

    val PanelShape = RectangleShape
    val ChipShape = RectangleShape

    // Backwards-compatible aliases used by existing components.
    val PanelFill = SurfacePanel
    val ChipFill = SurfaceSecondary
    val ChipBorder = SubtleBorder
    val Divider = SubtleBorder
    val Shape = PanelShape
}

/** Smallest size of a tappable area (Android accessibility guidelines). */
internal val MinTouchTarget = 48.dp

/**
 * Invisible space around a chip drawn [visualHeight] tall. Placed right after the click modifier and
 * before the background, it keeps the tappable area at [MinTouchTarget] while the chip looks the
 * same; the chip still grows with large fonts.
 */
internal fun Modifier.chipTouchTarget(visualHeight: Dp): Modifier =
    padding(vertical = (MinTouchTarget - visualHeight).coerceAtLeast(0.dp) / 2).heightIn(min = visualHeight)

/** Stops touches on empty parts of a panel from reaching the map and the controls underneath. */
internal fun Modifier.blockTouches(): Modifier = pointerInput(Unit) {}

/**
 * Uppercase condensed label used for section headers, tabs and buttons.
 */
@Composable
fun HudLabel(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = HudStyle.Text,
    fontSize: TextUnit = 14.sp,
    fontWeight: FontWeight = FontWeight.SemiBold,
    letterSpacing: TextUnit = 0.6.sp,
) {
    Text(
        text = text.uppercase(),
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        fontFamily = ViceCondensed,
        letterSpacing = letterSpacing,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * Pure white bold text with a crisp black stroke drawn underneath, legible directly over both
 * bright Day and dark Night map tiles without any background box.
 */
@Composable
fun OutlinedHudText(
    text: String,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight = FontWeight.ExtraBold,
    fontFamily: FontFamily = ViceSans,
    outlineWidth: Float = 4f,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    color: Color = Color.White,
) {
    val base = TextStyle(
        fontSize = fontSize,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        letterSpacing = letterSpacing,
        fontFeatureSettings = "tnum",
    )
    Box(modifier = modifier) {
        Text(
            text = text,
            color = HudInk,
            maxLines = 1,
            // Decoration only: screen readers must find the text once, in the fill below.
            modifier = Modifier.clearAndSetSemantics {},
            style = base.copy(drawStyle = Stroke(width = outlineWidth, join = StrokeJoin.Round)),
        )
        Text(text = text, color = color, maxLines = 1, style = base)
    }
}

/**
 * Compact segmented tab strip for settings dropdowns.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HudTabs(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    descriptions: List<String> = labels,
) {
    FlowRow(modifier = modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(index) })
                    .semantics { contentDescription = descriptions.getOrElse(index) { label } }
                    .widthIn(min = MinTouchTarget)
                    .chipTouchTarget(36.dp)
                    .clip(HudStyle.ChipShape)
                    .background(if (selected) HudStyle.SelectedFill else HudStyle.SurfaceSecondary)
                    .border(
                        1.dp,
                        if (selected) HudStyle.SelectedFill else HudStyle.SubtleBorder,
                        HudStyle.ChipShape,
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                HudLabel(
                    text = label,
                    color = if (selected) HudStyle.SelectedText else HudStyle.Text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
fun ModeSwitch(
    isMockMode: Boolean,
    onSelectGps: () -> Unit,
    onSelectMock: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HudTabs(
        labels = listOf(L10n.t("GPS"), "SIM"),
        selectedIndex = if (isMockMode) 1 else 0,
        onSelect = { index -> if (index == 0) onSelectGps() else onSelectMock() },
        descriptions = listOf(L10n.t("Modalità GPS reale"), L10n.t("Modalità simulazione")),
        modifier = modifier,
    )
}

@Composable
fun ThemeModeSwitch(
    mode: ThemeMode,
    onSelect: (ThemeMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val modes = listOf(ThemeMode.AUTO, ThemeMode.DAY, ThemeMode.NIGHT)
    HudTabs(
        labels = listOf(L10n.t("Auto"), L10n.t("Giorno"), L10n.t("Notte")),
        selectedIndex = modes.indexOf(mode),
        onSelect = { index -> onSelect(modes[index]) },
        descriptions = listOf(L10n.t("Tema automatico in base all'ora"), L10n.t("Tema giorno"), L10n.t("Tema notte")),
        modifier = modifier,
    )
}

@Composable
fun VoiceModeSwitch(
    mode: VoiceGuidanceMode,
    onSelect: (VoiceGuidanceMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val modes = listOf(VoiceGuidanceMode.FULL_VOICE, VoiceGuidanceMode.ALERTS_ONLY, VoiceGuidanceMode.MUTED)
    HudTabs(
        labels = listOf(L10n.t("Voce"), L10n.t("Breve"), L10n.t("Muto")),
        selectedIndex = modes.indexOf(mode),
        onSelect = { index -> onSelect(modes[index]) },
        descriptions = listOf(L10n.t("Guida vocale completa"), L10n.t("Solo avvisi imminenti"), L10n.t("Guida vocale muta")),
        modifier = modifier,
    )
}

/**
 * 48 dp square recenter button. In Explore it stays dark (with dimmed icon while already following);
 * when detached from follow mode or in overview it highlights with a thin pink border.
 */
@Composable
fun RecenterButton(
    onClick: () -> Unit,
    description: String,
    following: Boolean,
    modifier: Modifier = Modifier,
    highlightBorder: Boolean = !following,
) {
    val borderColor = if (highlightBorder) HudStyle.Pink else HudStyle.SubtleBorder
    val borderWidth = if (highlightBorder) 1.5.dp else 1.dp
    val glyphColor = if (following) HudStyle.Muted else HudStyle.Text
    Box(
        modifier = modifier
            .size(MinTouchTarget)
            .clip(HudStyle.PanelShape)
            .background(HudStyle.SurfacePanel)
            .border(borderWidth, borderColor, HudStyle.PanelShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(22.dp)) {
            val c = center
            val stroke = 2.dp.toPx()
            drawCircle(color = glyphColor, radius = size.minDimension * 0.24f, center = c, style = Stroke(width = stroke))
            drawCircle(color = glyphColor, radius = size.minDimension * 0.08f, center = c)
            val inner = size.minDimension * 0.34f
            val outer = size.minDimension * 0.5f
            drawLine(glyphColor, Offset(c.x, c.y - inner), Offset(c.x, c.y - outer), stroke, StrokeCap.Round)
            drawLine(glyphColor, Offset(c.x, c.y + inner), Offset(c.x, c.y + outer), stroke, StrokeCap.Round)
            drawLine(glyphColor, Offset(c.x - inner, c.y), Offset(c.x - outer, c.y), stroke, StrokeCap.Round)
            drawLine(glyphColor, Offset(c.x + inner, c.y), Offset(c.x + outer, c.y), stroke, StrokeCap.Round)
        }
    }
}

/**
 * Dark flat panel with `6.dp` radius, subtle hairline border and a `2.dp` pink accent line along
 * the top edge.
 */
@Composable
fun HudPanel(
    modifier: Modifier = Modifier,
    topAccent: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(HudStyle.PanelShape)
            .background(HudStyle.SurfacePanel)
            .border(1.dp, HudStyle.SubtleBorder, HudStyle.PanelShape)
            .then(
                if (topAccent) {
                    Modifier.drawBehind {
                        drawRect(color = HudStyle.Pink, size = size.copy(height = 2.dp.toPx()))
                    }
                } else {
                    Modifier
                },
            )
            .blockTouches()
            .padding(contentPadding),
    ) {
        content()
    }
}

/**
 * Compact action row used inside the initial permission panel.
 */
@Composable
fun HudMenuRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    highlighted: Boolean = false,
    minHeight: Dp = MinTouchTarget,
) {
    val bgColor = if (highlighted) HudStyle.Pink else HudStyle.SurfaceSecondary
    val textColor = if (highlighted) HudStyle.SelectedText else HudStyle.Text
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .heightIn(min = minHeight)
            .clip(HudStyle.PanelShape)
            .background(bgColor)
            .border(
                1.dp,
                if (highlighted) HudStyle.Pink else HudStyle.SubtleBorder,
                HudStyle.PanelShape,
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = ViceSans,
            modifier = Modifier.weight(1f),
        )
        if (value != null) {
            Text(
                text = value,
                color = if (highlighted) HudStyle.SelectedText.copy(alpha = 0.78f) else HudStyle.Muted,
                fontSize = 13.sp,
                fontFamily = ViceSans,
            )
            Spacer(modifier = Modifier.width(10.dp))
        }
        Canvas(modifier = Modifier.size(width = 7.dp, height = 11.dp)) {
            val stroke = 1.8.dp.toPx()
            drawLine(textColor, Offset(size.width * 0.15f, 0f), Offset(size.width * 0.85f, size.height / 2f), stroke, StrokeCap.Round)
            drawLine(textColor, Offset(size.width * 0.85f, size.height / 2f), Offset(size.width * 0.15f, size.height), stroke, StrokeCap.Round)
        }
    }
}
