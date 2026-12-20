package com.vicemaps.vicenav.i18n

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.navigation.ItalianManeuverFormatter
import com.vicemaps.vicenav.routing.WeatherForecast
import com.vicemaps.vicenav.routing.model.RouteStep
import com.vicemaps.vicenav.search.OpeningHours
import com.vicemaps.vicenav.ui.components.formatDistance
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.time.LocalDateTime

class EnglishOutputTest {
    @Before
    fun english() = L10n.apply(AppLanguage.ENGLISH)

    @After
    fun italian() = L10n.apply(AppLanguage.ITALIAN)

    private fun step(type: String, modifier: String? = null, road: String = "", exit: Int? = null) = RouteStep(
        index = 1, distanceMeters = 300.0, durationSeconds = 30.0, roadName = road, roadRef = "",
        maneuverType = type, maneuverModifier = modifier, maneuverLocation = GeoPoint(45.0, 7.6),
        roundaboutExit = exit, lanes = emptyList(), geometryStartIndex = 0,
    )

    @Test
    fun `voice and banner speak natural English`() {
        assertEquals("In 300 metres, turn right onto Via Roma.", ItalianManeuverFormatter.formatTtsAnnouncement(step("turn", "right", "Via Roma"), spokenDistanceMeters = 292.0))
        assertEquals("At the roundabout, take the 3rd exit.", ItalianManeuverFormatter.formatTtsAnnouncement(step("roundabout", exit = 3)))
        assertEquals("You have arrived at your destination, on the left.", ItalianManeuverFormatter.formatTtsAnnouncement(step("arrive", "left")))
        assertEquals("Take the 1st exit • Corso Francia", ItalianManeuverFormatter.formatBannerInstruction(step("roundabout", road = "Corso Francia", exit = 1)))
        assertEquals("Keep left", ItalianManeuverFormatter.formatBannerInstruction(step("fork", "slight left")))
        assertEquals("1.4 km", ItalianManeuverFormatter.formatBannerDistance(1420.0))
        assertEquals("Speed camera in 300 metres, limit 50.", ItalianManeuverFormatter.formatSpeedCameraAnnouncement(310.0, 50))
        assertEquals("Recalculating route.", ItalianManeuverFormatter.formatRerouteAnnouncement())
    }

    @Test
    fun `labels numbers hours and weather switch to English`() {
        assertEquals("1.4 km", formatDistance(1420.0))
        assertEquals("Open · closes at 14:30", OpeningHours.statusAt("Tu-Su 12:00-14:30", LocalDateTime.of(2026, 12, 22, 13, 0))!!.label)
        assertEquals("Closed · opens Wed at 12:00", OpeningHours.statusAt("We-Su 12:00-15:00", LocalDateTime.of(2026, 12, 21, 16, 0))!!.label)
        assertEquals("7° · Rain 70%", WeatherForecast(7.1, 61, 70, 0).label)
        assertEquals("Restaurant", L10n.t("Ristorante"))
        assertEquals("Speed camera in 300 m", L10n.f("Autovelox tra {0}", "300 m"))
    }
}
