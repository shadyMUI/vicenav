package com.vicemaps.vicenav.navigation

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.routing.model.RouteStep
import com.vicemaps.vicenav.ui.components.formatDeltaMinutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ItalianManeuverFormatterTest {

    private fun step(
        type: String,
        modifier: String? = null,
        roadName: String = "",
        roadRef: String = "",
        exit: Int? = null,
        headsign: String = "",
    ) = RouteStep(
        index = 1,
        distanceMeters = 300.0,
        durationSeconds = 30.0,
        roadName = roadName,
        roadRef = roadRef,
        maneuverType = type,
        maneuverModifier = modifier,
        maneuverLocation = GeoPoint(25.78, -80.13),
        roundaboutExit = exit,
        lanes = emptyList(),
        geometryStartIndex = 1,
        headsign = headsign,
    )

    @Test
    fun `banner distance rounds cleanly by range`() {
        assertEquals("1,4 km", ItalianManeuverFormatter.formatBannerDistance(1420.0))
        assertEquals("14 km", ItalianManeuverFormatter.formatBannerDistance(14_200.0))
        assertEquals("450 m", ItalianManeuverFormatter.formatBannerDistance(462.0))
        assertEquals("80 m", ItalianManeuverFormatter.formatBannerDistance(83.0))
        assertEquals("10 m", ItalianManeuverFormatter.formatBannerDistance(9.0))
        assertEquals("0 m", ItalianManeuverFormatter.formatBannerDistance(2.0))
        assertEquals("1,0 km", ItalianManeuverFormatter.formatBannerDistance(980.0))
    }

    @Test
    fun `spoken distance and italian phrasing handle forks slight turns and exits`() {
        assertEquals("Tra 2 chilometri", ItalianManeuverFormatter.formatSpokenDistance(2010.0))
        assertEquals("Tra 1,5 chilometri", ItalianManeuverFormatter.formatSpokenDistance(1480.0))
        assertEquals("Tra 1 chilometro", ItalianManeuverFormatter.formatSpokenDistance(990.0))
        assertEquals("Tra 300 metri", ItalianManeuverFormatter.formatSpokenDistance(292.0))

        val straightFork = step(type = "fork", modifier = "straight")
        assertEquals("Mantieni la direzione", ItalianManeuverFormatter.formatBannerInstruction(straightFork))
        assertEquals("Mantieni la direzione.", ItalianManeuverFormatter.formatTtsAnnouncement(straightFork, 50))

        val slightRight = step(type = "turn", modifier = "slight right")
        assertEquals("Svolta leggermente a destra", ItalianManeuverFormatter.formatBannerInstruction(slightRight))

        val seventhExit = step(type = "roundabout", modifier = "right", exit = 7)
        assertEquals(
            "Tra 300 metri, alla rotonda prendi la settima uscita.",
            ItalianManeuverFormatter.formatTtsAnnouncement(seventhExit, spokenDistanceMeters = 310.0),
        )
    }

    @Test
    fun `formats exit signposts transit stops arrival side continue phrase and deltas`() {
        val exitStep = step(type = "off ramp", modifier = "slight right").copy(
            exitCode = "12A",
            destinationSign = "A4: Venezia, Bergamo",
        )
        assertEquals("Uscita 12A • A4: Venezia", ItalianManeuverFormatter.formatBannerInstruction(exitStep))
        assertEquals(
            "Prendi l'uscita 12A verso A4: Venezia.",
            ItalianManeuverFormatter.formatTtsAnnouncement(exitStep, thresholdMeters = 50),
        )

        val transitStep = step(type = "transit", roadName = "M1").copy(
            transitStopsCount = 4,
            transitAlightStop = "LORETO M1",
        )
        assertEquals("Scendi a LORETO M1 (4 fermate)", ItalianManeuverFormatter.formatTransitSubtext(transitStep))

        assertEquals("La destinazione è sulla tua destra", ItalianManeuverFormatter.formatArrivalSide("right"))
        assertEquals(
            "Sei arrivato a destinazione sulla sinistra.",
            ItalianManeuverFormatter.formatTtsAnnouncement(step(type = "arrive", modifier = "left"), null),
        )
        assertEquals(
            "Prosegui dritto per 3 chilometri su A4.",
            ItalianManeuverFormatter.formatContinueAnnouncement(3020.0, "A4"),
        )
        assertEquals("", formatDeltaMinutes(20.0))
        assertEquals("+4 min", formatDeltaMinutes(240.0))
        assertEquals("-2 min", formatDeltaMinutes(-120.0))
    }

    @Test
    fun `formats turns with and without road names`() {
        val named = step(type = "turn", modifier = "right", roadName = "Via Roma")
        assertEquals("Su Via Roma", ItalianManeuverFormatter.formatBannerInstruction(named))
        assertEquals(
            "Tra cinquecento metri, gira a destra su Via Roma.",
            ItalianManeuverFormatter.formatTtsAnnouncement(named, 500),
        )
        assertEquals(
            "Gira a destra su Via Roma.",
            ItalianManeuverFormatter.formatTtsAnnouncement(named, 50),
        )

        val unnamed = step(type = "turn", modifier = "left", roadName = "")
        assertEquals("Gira a sinistra", ItalianManeuverFormatter.formatBannerInstruction(unnamed))
        val ttsUnnamed = ItalianManeuverFormatter.formatTtsAnnouncement(unnamed, 200)
        assertEquals("Tra duecento metri, gira a sinistra.", ttsUnnamed)
        assertFalse(ttsUnnamed.contains("su "))
    }

    @Test
    fun `formats roundabouts forks uturns and arrival`() {
        val roundabout = step(type = "roundabout", modifier = "right", roadName = "Corso Alfieri", exit = 2)
        assertEquals("Prendi la 2ª uscita • Corso Alfieri", ItalianManeuverFormatter.formatBannerInstruction(roundabout))
        assertEquals(
            "Tra duecento metri, alla rotonda prendi la seconda uscita su Corso Alfieri.",
            ItalianManeuverFormatter.formatTtsAnnouncement(roundabout, 200),
        )

        val fork = step(type = "fork", modifier = "slight right", roadRef = "A21")
        assertEquals("Mantieni la destra • A21", ItalianManeuverFormatter.formatBannerInstruction(fork))

        val uturn = step(type = "turn", modifier = "uturn")
        assertEquals("Fai inversione a U", ItalianManeuverFormatter.formatBannerInstruction(uturn))
        assertEquals("Fai inversione a U.", ItalianManeuverFormatter.formatTtsAnnouncement(uturn, 50))

        val arrive = step(type = "arrive")
        assertEquals("Destinazione", ItalianManeuverFormatter.formatBannerInstruction(arrive))
        assertEquals("Sei arrivato a destinazione.", ItalianManeuverFormatter.formatTtsAnnouncement(arrive, null))
    }

    @Test
    fun `formats transit and walk steps`() {
        val transit = step(type = "transit", roadName = "M1", headsign = "sesto 1 maggio")
        assertEquals("Prendi M1 → Sesto 1 maggio", ItalianManeuverFormatter.formatBannerInstruction(transit))
        assertEquals("Prendi M1", ItalianManeuverFormatter.formatNextHint(transit))
        assertEquals(
            "Prendi M1 direzione sesto 1 maggio.",
            ItalianManeuverFormatter.formatTtsAnnouncement(transit, 50),
        )
        assertEquals(
            "Tra duecento metri, prendi M1 direzione sesto 1 maggio.",
            ItalianManeuverFormatter.formatTtsAnnouncement(transit, 200),
        )

        val walk = step(type = "walk", roadName = "DUOMO M1")
        assertEquals("A piedi fino a DUOMO M1", ItalianManeuverFormatter.formatBannerInstruction(walk))
        assertEquals("A piedi fino a DUOMO M1", ItalianManeuverFormatter.formatNextHint(walk))
        assertEquals("Prosegui a piedi fino a DUOMO M1.", ItalianManeuverFormatter.formatTtsAnnouncement(walk, 50))
    }
}
