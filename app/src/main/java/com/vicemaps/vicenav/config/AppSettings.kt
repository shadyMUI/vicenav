package com.vicemaps.vicenav.config

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.routing.TravelMode
import com.vicemaps.vicenav.i18n.AppLanguage
import com.vicemaps.vicenav.trips.TripRecord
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

/** Visual base/overlay layer selectable from the Explore map layers button. */
@Serializable
enum class MapLayerMode(val label: String) {
    DEFAULT("Standard"),
    SATELLITE("Satellite"),
    TRANSIT("Trasporti"),
    BIKE("Bici"),
}

/** Category of a locally saved place (Home, Work, or starred favorite). */
@Serializable
enum class SavedPlaceKind { HOME, WORK, FAVORITE }

/** User-saved place persisted inside [AppSettings]. */
@Serializable
data class SavedPlace(
    val id: String,
    val title: String,
    val subtitle: String,
    val location: GeoPoint,
    val kind: SavedPlaceKind = SavedPlaceKind.FAVORITE,
    val iconId: String = "poi_place",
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
    /** Cinematic camera flight on destination search (persisted, default ON). */
    val cameraSwitchAnimation: Boolean = true,
    /** Locally saved places (Home, Work and starred favorites). */
    val savedPlaces: List<SavedPlace> = emptyList(),
    /** Selected map layer (Standard, Satellite, Transit, Bike). */
    val mapLayerMode: MapLayerMode = MapLayerMode.DEFAULT,
    /** Buildings drawn at their real height (ON) or as low blocks (OFF). */
    val buildings3d: Boolean = true,
    /** Guided trips, newest first (kept only on the phone). */
    val trips: List<TripRecord> = emptyList(),
    /** Interface and voice language. */
    val language: AppLanguage = AppLanguage.SYSTEM,
)
