package com.vicemaps.vicenav.ui.components

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.i18n.AppLanguage
import com.vicemaps.vicenav.i18n.L10n
import com.vicemaps.vicenav.navigation.SpeedCameraAlert
import com.vicemaps.vicenav.routing.model.LaneInfo
import com.vicemaps.vicenav.routing.model.RouteResult
import com.vicemaps.vicenav.routing.model.RouteStep
import com.vicemaps.vicenav.search.PlaceSuggestion
import com.vicemaps.vicenav.ui.drive.NavigationUiState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class HudLogicTest {
    private val point = GeoPoint(45.0, 7.6)
    private val place = PlaceSuggestion(id = "p", title = "Duomo", subtitle = "", location = point)
    private val navigating = NavigationUiState.Navigating(
        destination = place,
        route = RouteResult(
            coordinates = listOf(point, GeoPoint(45.01, 7.6)),
            totalDistanceMeters = 1_100.0,
            totalDurationSeconds = 120.0,
        ),
        currentStep = RouteStep(
            index = 0, distanceMeters = 300.0, durationSeconds = 30.0, roadName = "", roadRef = "",
            maneuverType = "turn", maneuverModifier = "right", maneuverLocation = point,
            roundaboutExit = null, lanes = emptyList(), geometryStartIndex = 0,
        ),
        distanceToNextManeuverMeters = 300.0,
        remainingDistanceMeters = 1_100.0,
        remainingDurationSeconds = 120.0,
    )

    @Before
    fun italian() = L10n.apply(AppLanguage.ITALIAN)

    @After
    fun reset() = L10n.apply(AppLanguage.ITALIAN)

    @Test
    fun `back during guidance never reaches the system, which would finish the activity`() {
        assertEquals(BackAction.MOVE_TO_BACKGROUND, backActionFor(navigating))
        assertEquals(BackAction.LEAVE_OVERVIEW, backActionFor(navigating.copy(isOverviewMode = true)))
        assertEquals(
            BackAction.CLOSE_SEARCH,
            backActionFor(NavigationUiState.Searching(addStopMode = true, addStopDuringNavigation = true)),
        )
    }

    @Test
    fun `back closes the topmost layer first`() {
        val explore = NavigationUiState.Explore
        assertEquals(
            BackAction.CLOSE_OFFLINE_MAPS,
            backActionFor(explore, offlineMapsOpen = true, tripHistoryOpen = true, settingsOpen = true),
        )
        assertEquals(BackAction.CLOSE_TRIP_HISTORY, backActionFor(explore, tripHistoryOpen = true, poiSelected = true))
        assertEquals(BackAction.CLOSE_SETTINGS, backActionFor(explore, settingsOpen = true, poiSelected = true))
        assertEquals(BackAction.CLOSE_LAYERS, backActionFor(explore, layersOpen = true, poiSelected = true))
        assertEquals(BackAction.CLOSE_POI_CARD, backActionFor(explore, poiSelected = true))
        assertNull(backActionFor(explore))
        val onMap = NavigationUiState.Searching(showResultsOnMap = true)
        assertEquals(BackAction.CLOSE_POI_CARD, backActionFor(onMap, poiSelected = true))
        assertEquals(BackAction.CLOSE_SEARCH, backActionFor(onMap))
        assertEquals(BackAction.EXIT_NAVIGATION, backActionFor(NavigationUiState.RoutePreview(place)))
        assertEquals(BackAction.EXIT_NAVIGATION, backActionFor(NavigationUiState.Arrived(place)))
    }

    @Test
    fun `a phone tag with several numbers is split, slashes belong to the number`() {
        assertEquals(listOf("+39 055 123456", "+39 333 1234567"), splitPhoneNumbers("+39 055 123456;+39 333 1234567"))
        assertEquals(listOf("055/123456"), splitPhoneNumbers("055/123456"))
        assertEquals(listOf("055 1", "055 2"), splitPhoneNumbers(" 055 1, 055 2 ; ;055 1"))
        assertEquals(emptyList<String>(), splitPhoneNumbers("n/d"))
        assertEquals("+39055123456", dialableDigits("+39 055/123-456"))
    }

    @Test
    fun `voice search listens in the app language`() {
        assertEquals("it-IT", speechLanguageTag())
        L10n.apply(AppLanguage.ENGLISH)
        assertEquals("en-GB", speechLanguageTag())
    }

    @Test
    fun `lane advice is described in words`() {
        fun lanes(vararg valid: Boolean) = valid.map { LaneInfo(indications = listOf("straight"), valid = it) }
        assertEquals("Usa le corsie 2, 3 di 4, da sinistra", laneGuidanceDescription(lanes(false, true, true, false)))
        assertEquals("Usa la corsia 1 di 3, da sinistra", laneGuidanceDescription(lanes(true, false, false)))
        assertEquals("Tutte le corsie vanno bene", laneGuidanceDescription(lanes(true, true)))
        assertEquals("2 corsie", laneGuidanceDescription(lanes(false, false)))
    }

    @Test
    fun `speed camera description includes the limit when known`() {
        val alert = SpeedCameraAlert(distanceMeters = 300.0, limitKmh = 50, announce = false)
        assertEquals("Autovelox tra 300 m, limite 50 chilometri orari", speedCameraDescription(alert))
        assertEquals("Autovelox tra 300 m", speedCameraDescription(alert.copy(limitKmh = null)))
    }

    @Test
    fun `search area threshold uses the 512 dp zoom levels of MapLibre`() {
        // 78271.517 / 2^12 * 140 on the equator: a third of the screen, not two thirds.
        assertEquals(2_675.3, searchAreaThresholdMeters(lat = 0.0, zoom = 12.0), 0.5)
        assertEquals(400.0, searchAreaThresholdMeters(lat = 45.0, zoom = 17.0), 0.0)
    }
}
