package com.vicemaps.vicenav.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.vicemaps.vicenav.core.model.HudPalette

/**
 * Resolved HUD colors shared by the Compose components.
 */
@Immutable
data class VicePalette(
    val background: Color,
    val surface: Color,
    val primary: Color,
    val secondary: Color,
    val accent: Color,
    val onSurface: Color,
    val muted: Color,
)

val LocalVicePalette = staticCompositionLocalOf { HudPalette.Fallback.toVicePalette() }

fun HudPalette.toVicePalette(): VicePalette = VicePalette(
    background = parseHexColor(background, Color(0xFF101622)),
    surface = parseHexColor(surface, Color(0xFF0B0C0E)),
    primary = parseHexColor(primary, Color(0xFFFFFFFF)),
    secondary = parseHexColor(secondary, Color(0xFFFF4D9E)),
    accent = parseHexColor(accent, Color(0xFFFF4D9E)),
    onSurface = parseHexColor(onSurface, Color(0xFFFFFFFF)),
    muted = parseHexColor(muted, Color(0xFF9AA1AC)),
)

fun parseHexColor(hex: String, fallback: Color): Color {
    val cleaned = hex.trim().removePrefix("#")
    val parsed = when (cleaned.length) {
        6 -> cleaned.toLongOrNull(16)?.let { 0xFF000000L or it }
        8 -> cleaned.toLongOrNull(16)
        else -> null
    }
    return if (parsed != null) Color(parsed) else fallback
}

@Composable
fun ViceNavTheme(palette: HudPalette, content: @Composable () -> Unit) {
    val vicePalette = remember(palette) { palette.toVicePalette() }
    val colorScheme = remember(vicePalette) {
        darkColorScheme(
            primary = vicePalette.primary,
            onPrimary = vicePalette.background,
            secondary = vicePalette.secondary,
            onSecondary = Color(0xFF0B0C0E),
            tertiary = vicePalette.accent,
            background = vicePalette.background,
            onBackground = vicePalette.onSurface,
            surface = vicePalette.surface,
            onSurface = vicePalette.onSurface,
            surfaceVariant = vicePalette.surface,
            onSurfaceVariant = vicePalette.muted,
            outline = vicePalette.muted,
        )
    }
    CompositionLocalProvider(LocalVicePalette provides vicePalette) {
        MaterialTheme(colorScheme = colorScheme, typography = ViceTypography, content = content)
    }
}
