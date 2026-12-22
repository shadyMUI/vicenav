package com.vicemaps.vicenav.navigation

import com.vicemaps.vicenav.i18n.AppLanguage
import com.vicemaps.vicenav.i18n.L10n
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActiveNavigationTest {
    @After
    fun backToItalian() = L10n.apply(AppLanguage.ITALIAN)

    private val state = ActiveNavigation(
        destinationTitle = "Lingotto",
        instruction = "Su Via Roma",
        distanceText = "200 m",
        remainingDistanceMeters = 5_200.0,
        remainingDurationSeconds = 840.0,
        arrivalClock = "17:42",
    )

    @Test
    fun `notification tells the next maneuver first and then the arrival`() {
        assertEquals("200 m • Su Via Roma", state.maneuverLine())
        assertEquals("200 m • Su Via Roma\nArrivo 17:42 • 14 min • 5,2 km", state.expandedText())
    }

    @Test
    fun `arrival line follows the app language and computes a missing clock`() {
        L10n.apply(AppLanguage.ENGLISH)
        assertEquals("Arrival 17:42 • 14 min • 5.2 km", state.arrivalLine())
        assertTrue(Regex("""Arrival \d\d:\d\d • .*""").matches(state.copy(arrivalClock = null).arrivalLine()))
    }
}
