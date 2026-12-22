package com.vicemaps.vicenav.i18n

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.navigation.ItalianManeuverFormatter
import com.vicemaps.vicenav.routing.model.RouteStep
import com.vicemaps.vicenav.search.OpeningHours
import com.vicemaps.vicenav.ui.components.formatDistance
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** Every maneuver sentence in every language: no placeholder, double space or Italian left. */
class TranslatedVoiceTest {
    @After
    fun italian() = L10n.apply(AppLanguage.ITALIAN)

    private fun step(
        type: String,
        modifier: String?,
        road: String,
        exit: Int? = null,
        code: String = "",
        sign: String = "",
        headsign: String = "",
    ) = RouteStep(
        index = 1, distanceMeters = 300.0, durationSeconds = 30.0, roadName = road, roadRef = "",
        maneuverType = type, maneuverModifier = modifier, maneuverLocation = GeoPoint(45.0, 7.6),
        roundaboutExit = exit, lanes = emptyList(), geometryStartIndex = 0,
        exitCode = code, destinationSign = sign, headsign = headsign,
        transitAlightStop = "Porta Nuova", transitStopsCount = exit ?: 0,
    )

    private val steps = buildList {
        val modifiers = listOf(null, "straight", "left", "slight left", "sharp left", "right", "slight right", "sharp right", "uturn")
        for (road in listOf("", "Via Roma")) {
            for (type in listOf("turn", "fork", "off ramp", "on ramp", "merge", "arrive", "exit roundabout")) {
                modifiers.forEach { add(step(type, it, road)) }
            }
            for (exit in listOf(null, 1, 2, 3, 10, 12)) {
                add(step("roundabout", null, road, exit))
                add(step("transit", null, road, exit, headsign = "Lingotto"))
            }
            add(step("walk", null, road))
            add(step("waypoint", null, road))
            add(step("off ramp", "right", road, code = "12B"))
            add(step("off ramp", "right", road, code = "12B", sign = "Milano, Torino"))
        }
    }

    private fun sentences(): List<String> = steps.flatMap { step ->
        listOfNotNull(
            ItalianManeuverFormatter.formatBannerInstruction(step),
            ItalianManeuverFormatter.formatNextHint(step),
            ItalianManeuverFormatter.formatTransitSubtext(step),
            ItalianManeuverFormatter.formatArrivalSide(step.maneuverModifier),
            ItalianManeuverFormatter.formatTtsAnnouncement(step),
            ItalianManeuverFormatter.formatTtsAnnouncement(step, spokenDistanceMeters = 300.0),
            ItalianManeuverFormatter.formatTtsAnnouncement(step, thresholdMeters = 1000),
        )
    } + listOf(80.0, 300.0, 990.0, 1000.0, 1500.0, 2000.0, 7000.0).flatMap {
        listOf(
            ItalianManeuverFormatter.formatSpokenDistance(it),
            ItalianManeuverFormatter.formatContinueAnnouncement(it, ""),
            ItalianManeuverFormatter.formatContinueAnnouncement(it, "A4"),
        )
    } + listOf(
        ItalianManeuverFormatter.formatRerouteAnnouncement(),
        ItalianManeuverFormatter.formatSpeedCameraAnnouncement(310.0, null),
        ItalianManeuverFormatter.formatSpeedCameraAnnouncement(310.0, 50),
        ItalianManeuverFormatter.formatFasterRouteAnnouncement(60),
        ItalianManeuverFormatter.formatFasterRouteAnnouncement(240),
    )

    @Test
    fun `sentences are complete in every language`() {
        L10n.apply(AppLanguage.ITALIAN)
        val italian = sentences().filter { it.contains(' ') }.toSet()
        for (language in AppLanguage.entries - AppLanguage.SYSTEM - AppLanguage.ITALIAN) {
            L10n.apply(language)
            val all = sentences()
            for (text in all) {
                assertFalse("$language: $text", text.contains('{') || text.contains("  ") || text != text.trim())
                assertFalse("$language starts with a small letter: $text", text.first().isLowerCase())
            }
            // Short words can be the same in two languages, whole sentences cannot.
            val same = all.filter { it in italian && it.length > 20 }
            assertTrue("$language: $same", same.isEmpty())
        }
    }

    @Test
    fun `numbers and hours follow the language`() {
        val now = LocalDateTime.of(2026, 12, 22, 13, 0)
        for (language in AppLanguage.entries - AppLanguage.SYSTEM) {
            L10n.apply(language)
            assertEquals("$language", if (language == AppLanguage.ENGLISH) "1.4 km" else "1,4 km", formatDistance(1420.0))
            assertEquals("$language", formatDistance(1420.0), ItalianManeuverFormatter.formatBannerDistance(1420.0))
            for (hours in listOf("24/7", "Tu-Su 12:00-14:30", "We-Su 12:00-15:00", "Fr 12:00-15:00")) {
                val label = OpeningHours.statusAt(hours, now)!!.label
                assertFalse("$language: $label", label.contains('{'))
            }
        }
    }
}
