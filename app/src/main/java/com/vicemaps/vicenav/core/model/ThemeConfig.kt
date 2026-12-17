package com.vicemaps.vicenav.core.model

import kotlinx.serialization.Serializable

/**
 * Visual configuration of a map theme: the MapLibre style asset and the HUD color palette.
 * Loaded from `assets/themes/<theme>/palette.json`.
 */
@Serializable
data class ThemeConfig(
    val id: String,
    val displayName: String,
    val styleAsset: String,
    val hud: HudPalette,
)

/**
 * ARGB hex colors used by the Compose HUD and by the Android Auto renderer later on.
 */
@Serializable
data class HudPalette(
    val background: String,
    val surface: String,
    val primary: String,
    val secondary: String,
    val accent: String,
    val onSurface: String,
    val muted: String,
) {
    companion object {
        val Fallback = HudPalette(
            background = "#101622",
            surface = "#0B0C0E",
            primary = "#FFFFFF",
            secondary = "#FF4D9E",
            accent = "#FF4D9E",
            onSurface = "#FFFFFF",
            muted = "#9AA1AC",
        )
    }
}
