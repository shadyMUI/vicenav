package com.vicemaps.vicenav.themes

import android.content.Context
import com.vicemaps.vicenav.config.ThemeMode
import com.vicemaps.vicenav.core.model.ThemeConfig
import com.vicemaps.vicenav.map.StyleLoader
import kotlinx.serialization.json.Json
import java.time.LocalTime

/**
 * A theme ready to be applied: the parsed [ThemeConfig] (palette + asset paths) and the raw
 * MapLibre style JSON read from `assets/`.
 */
data class LoadedTheme(
    val config: ThemeConfig,
    val styleJson: String,
)

/**
 * Loads themes from `assets/themes/<id>/`:
 * - `palette.json` -> [ThemeConfig] with HUD colors and the style asset path
 * - `style.json` -> MapLibre style handed to the map as a local file (no remote style host)
 */
class ThemeRepository(context: Context) {
    private val styleLoader = StyleLoader(context.applicationContext.assets)
    private val json = Json { ignoreUnknownKeys = true }

    fun loadTheme(themeId: String): LoadedTheme {
        val paletteAsset = "$THEMES_DIR/$themeId/${PALETTE_FILE_NAME}"
        val config = json.decodeFromString<ThemeConfig>(styleLoader.readAsset(paletteAsset))
        val styleJson = styleLoader.loadStyleJson(config.styleAsset)
        return LoadedTheme(config = config, styleJson = styleJson)
    }

    companion object {
        const val DAY_THEME_ID = "vice_day"
        const val NIGHT_THEME_ID = "vice_night"

        /** Daylight window used by [ThemeMode.AUTO]: 07:00 (inclusive) to 19:30 (exclusive). */
        private val DAY_START: LocalTime = LocalTime.of(7, 0)
        private val DAY_END: LocalTime = LocalTime.of(19, 30)

        /** Resolves the theme id for [mode] at local time [now]. */
        fun themeIdFor(mode: ThemeMode, now: LocalTime = LocalTime.now()): String = when (mode) {
            ThemeMode.DAY -> DAY_THEME_ID
            ThemeMode.NIGHT -> NIGHT_THEME_ID
            ThemeMode.AUTO -> if (!now.isBefore(DAY_START) && now.isBefore(DAY_END)) {
                DAY_THEME_ID
            } else {
                NIGHT_THEME_ID
            }
        }

        private const val THEMES_DIR = "themes"
        private const val PALETTE_FILE_NAME = "palette.json"
    }
}
