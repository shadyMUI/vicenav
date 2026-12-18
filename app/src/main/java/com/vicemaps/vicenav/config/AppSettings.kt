package com.vicemaps.vicenav.config

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.routing.TravelMode
import kotlinx.serialization.Serializable

/**
 * How the map theme is chosen: following the clock or pinned to Day / Night.
 */
@Serializable
enum class ThemeMode { AUTO, DAY, NIGHT }

/**
 * Spoken navigation cue level.
 * - [FULL_VOICE]: 500 m, 200 m and 50 m prompts plus reroute and arrival.
 * - [ALERTS_ONLY]: imminent 50 m turns, reroute and arrival only.
 * - [MUTED]: completely silent.
 */
@Serializable
enum class VoiceGuidanceMode { FULL_VOICE, ALERTS_ONLY, MUTED }

/**
 * Saved recent destination persisted inside [AppSettings].
 */
@Serializable
data class RecentDestination(
    val id: String,
    val title: String,
    val subtitle: String,
    val location: GeoPoint,
)

/**
 * User preferences persisted as JSON through DataStore.
 */
@Serializable
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.AUTO,
    val mockMode: Boolean = false,
    val voiceMode: VoiceGuidanceMode = VoiceGuidanceMode.FULL_VOICE,
    val recentDestinations: List<RecentDestination> = emptyList(),
    val poiIconsEnabled: Boolean = true,
    val travelMode: TravelMode = TravelMode.CAR,
    /** Car route filters: avoid toll roads / motorways. */
    val avoidTolls: Boolean = false,
    val avoidMotorways: Boolean = false,
)
