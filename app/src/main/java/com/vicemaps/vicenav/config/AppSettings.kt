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

/** True when this saved favourite is the place identified by [ref] and [name] at [point]. */
fun SavedPlace.isSamePlace(ref: String?, name: String, point: GeoPoint): Boolean {
    if (ref != null && id == ref) return true
    if (location.distanceTo(point) > SAME_PLACE_METERS) return false
    // Two different map elements this close are neighbours, unless one place is mapped twice.
    return ref == null || !OSM_ELEMENT_ID.matches(id) || title.equals(name, ignoreCase = true)
}

/** The favourite matching the place, preferring the exact map element over a near one. */
fun List<SavedPlace>.findFavorite(ref: String?, name: String, point: GeoPoint): SavedPlace? {
    val favorites = filter { it.kind == SavedPlaceKind.FAVORITE }
    return favorites.firstOrNull { ref != null && it.id == ref }
        ?: favorites.firstOrNull { it.isSamePlace(ref, name, point) }
}

private const val SAME_PLACE_METERS = 25.0
private val OSM_ELEMENT_ID = Regex("[NWR]\\d+")

/** Guidance in progress, kept so it can be offered again if the app is closed on the way. */
@Serializable
data class ResumableTrip(
    val destination: RecentDestination,
    val stops: List<RecentDestination> = emptyList(),
    val mode: TravelMode = TravelMode.CAR,
    val savedAtMillis: Long,
) {
    fun isFresh(nowMillis: Long): Boolean = nowMillis - savedAtMillis in 0..MAX_AGE_MILLIS

    companion object {
        const val MAX_AGE_MILLIS = 6 * 60 * 60_000L
    }
}

const val MAX_RECENT_SEARCHES = 6

/** [text] first, without repeating it, at most [MAX_RECENT_SEARCHES]. */
fun List<String>.withRecentSearch(text: String): List<String> {
    val clean = text.trim().replace(Regex("\\s+"), " ")
    if (clean.isEmpty()) return this
    return (listOf(clean) + filterNot { it.equals(clean, ignoreCase = true) }).take(MAX_RECENT_SEARCHES)
}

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
    /** Volume of the spoken instructions, 0..1 of the media volume. */
    val voiceVolume: Float = 1f,
    /** Texts searched last, newest first. */
    val recentSearches: List<String> = emptyList(),
    /** Guidance interrupted by the app being closed. */
    val resumableTrip: ResumableTrip? = null,
)
