package com.vicemaps.vicenav.ui.components

import com.vicemaps.vicenav.i18n.L10n
import com.vicemaps.vicenav.navigation.SpeedCameraAlert
import com.vicemaps.vicenav.routing.model.LaneInfo
import com.vicemaps.vicenav.ui.drive.NavigationUiState
import kotlin.math.cos
import kotlin.math.pow

// Android-free rules behind the HUD, kept apart from the composables so they can be unit tested.

// region Accessibility texts

/** Lane advice for screen readers, counting from the left: "Usa le corsie 2, 3 di 4, da sinistra". */
fun laneGuidanceDescription(lanes: List<LaneInfo>): String {
    val valid = lanes.mapIndexedNotNull { index, lane -> (index + 1).takeIf { lane.valid } }
    return when (valid.size) {
        0 -> L10n.f("{0} corsie", lanes.size)
        lanes.size -> L10n.t("Tutte le corsie vanno bene")
        1 -> L10n.f("Usa la corsia {0} di {1}, da sinistra", valid.first(), lanes.size)
        else -> L10n.f("Usa le corsie {0} di {1}, da sinistra", valid.joinToString(", "), lanes.size)
    }
}

/** Everything shown on the speed camera badge in one sentence. */
fun speedCameraDescription(alert: SpeedCameraAlert): String {
    val distance = formatDistance(alert.distanceMeters)
    val limit = alert.limitKmh ?: return L10n.f("Autovelox tra {0}", distance)
    return L10n.f("Autovelox tra {0}, limite {1} chilometri orari", distance, limit)
}

// endregion

// region Place card

/**
 * Numbers in an OSM `phone` tag, where several are separated by ";" (sometimes ","). "/" is not a
 * separator: "055/123456" is a single number.
 */
fun splitPhoneNumbers(tag: String): List<String> =
    tag.split(';', ',').map { it.trim() }.filter { part -> part.any(Char::isDigit) }.distinct()

/** Characters of [phone] the dialer understands. */
fun dialableDigits(phone: String): String =
    phone.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }

// endregion

// region Search

/** Speech recognition language matching the app language. */
fun speechLanguageTag(): String = if (L10n.isEnglish) "en-GB" else "it-IT"

/** Map distance after which "Cerca in questa zona" appears: about a third of the screen width. */
fun searchAreaThresholdMeters(lat: Double, zoom: Double): Double {
    // MapLibre zoom levels are based on a world of 512 dp at zoom 0.
    val metersPerDp = 78_271.517 * cos(Math.toRadians(lat)) / 2.0.pow(zoom)
    return (metersPerDp * 140.0).coerceAtLeast(400.0)
}

// endregion

// region Back button

/** What the system Back button does, from the topmost layer down. */
enum class BackAction {
    CLOSE_OFFLINE_MAPS,
    CLOSE_TRIP_HISTORY,
    CLOSE_SETTINGS,
    CLOSE_LAYERS,
    CLOSE_POI_CARD,
    CLOSE_SEARCH,
    EXIT_NAVIGATION,
    LEAVE_OVERVIEW,

    /** Active guidance: hide the app without finishing the activity, which would end the trip. */
    MOVE_TO_BACKGROUND,
}

/** Back action for the current screen, or null to leave Back to the system. */
fun backActionFor(
    nav: NavigationUiState,
    offlineMapsOpen: Boolean = false,
    tripHistoryOpen: Boolean = false,
    settingsOpen: Boolean = false,
    layersOpen: Boolean = false,
    poiSelected: Boolean = false,
): BackAction? = when {
    offlineMapsOpen -> BackAction.CLOSE_OFFLINE_MAPS
    tripHistoryOpen -> BackAction.CLOSE_TRIP_HISTORY
    settingsOpen -> BackAction.CLOSE_SETTINGS
    layersOpen -> BackAction.CLOSE_LAYERS
    else -> when (nav) {
        is NavigationUiState.Explore -> BackAction.CLOSE_POI_CARD.takeIf { poiSelected }
        is NavigationUiState.Searching ->
            if (nav.showResultsOnMap && poiSelected) BackAction.CLOSE_POI_CARD else BackAction.CLOSE_SEARCH
        is NavigationUiState.RoutePreview, is NavigationUiState.Arrived -> BackAction.EXIT_NAVIGATION
        is NavigationUiState.Navigating ->
            if (nav.isOverviewMode) BackAction.LEAVE_OVERVIEW else BackAction.MOVE_TO_BACKGROUND
    }
}

// endregion
