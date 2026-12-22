package com.vicemaps.vicenav.navigation

import com.vicemaps.vicenav.config.VoiceGuidanceMode
import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.routing.model.RouteStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicePromptPlannerTest {
    private val planner = VoicePromptPlanner()

    private fun update(
        distance: Double,
        type: String = "turn",
        road: String = "Via Roma",
        currentRoad: String = "A4",
        arrived: Boolean = false,
        stepIndex: Int = 1,
    ): NavigationUpdate {
        val here = GeoPoint(45.0, 7.6)
        val step = RouteStep(
            index = stepIndex, distanceMeters = 0.0, durationSeconds = 0.0, roadName = road, roadRef = "",
            maneuverType = type, maneuverModifier = "right", maneuverLocation = here,
            roundaboutExit = null, lanes = emptyList(), geometryStartIndex = 1,
        )
        return NavigationUpdate(
            closestPointOnRoute = here,
            crossTrackDistanceMeters = 0.0,
            alongMeters = 0.0,
            remainingRouteCoordinates = emptyList(),
            passedTailCoordinates = emptyList(),
            currentStepIndex = stepIndex,
            currentStep = step,
            nextStep = null,
            distanceBetweenCurrentAndNextStepMeters = null,
            lanes = emptyList(),
            approachDistanceMeters = 6_000.0,
            distanceToNextManeuverMeters = distance,
            remainingDistanceMeters = distance,
            remainingDurationSeconds = 0.0,
            arrived = arrived,
            rerouteRequired = false,
            backOnRoute = false,
            currentRoad = currentRoad,
        )
    }

    /** Sentence spoken for this update, if any. */
    private fun say(
        update: NavigationUpdate,
        speedKmh: Float,
        mode: VoiceGuidanceMode = VoiceGuidanceMode.FULL_VOICE,
    ): String? = planner.next(update, speedKmh, mode)?.also(planner::onSpoken)?.text

    /** Drives towards the maneuver with one fix per second; returns (distance, sentence) spoken. */
    private fun drive(from: Double, speedKmh: Float, type: String = "turn"): List<Pair<Double, String>> {
        val spoken = mutableListOf<Pair<Double, String>>()
        var distance = from
        while (distance >= 0.0) {
            say(update(distance, type), speedKmh)?.let { spoken += distance to it }
            distance -= speedKmh / 3.6
        }
        return spoken
    }

    @Test
    fun `at motorway speed the imminent prompt is not repeated by the 200 m one`() {
        assertEquals("Tra 250 metri, gira a destra su Via Roma.", say(update(226.0), 130f))
        assertNull(say(update(190.0), 130f))
        assertNull(say(update(154.0), 130f))
    }

    @Test
    fun `prompts for one maneuver leave time to finish the previous one`() {
        for (speed in listOf(30f, 50f, 72f, 90f, 110f, 130f)) {
            planner.reset()
            val spoken = drive(from = 1_200.0, speedKmh = speed)
            assertTrue("nothing spoken at $speed km/h", spoken.isNotEmpty())
            assertTrue("no imminent prompt at $speed km/h", spoken.last().first <= 240.0)
            spoken.zipWithNext { (earlier, _), (later, _) ->
                val seconds = (earlier - later) / (speed / 3.6)
                assertTrue("only $seconds s apart at $speed km/h", seconds >= 4.0)
            }
        }
    }

    @Test
    fun `continue straight names the road being driven`() {
        assertEquals("Prosegui dritto per 5 chilometri su A4.", say(update(5_000.0), 100f))
        assertNull(say(update(4_900.0), 100f))
        planner.reset()
        assertEquals("Prosegui dritto per 5 chilometri.", say(update(5_000.0, currentRoad = ""), 100f))
    }

    @Test
    fun `a stop is announced with its distance and reached only at the stop`() {
        for (speed in listOf(20f, 60f, 110f)) {
            planner.reset()
            val spoken = drive(from = 400.0, speedKmh = speed, type = "waypoint")
            val reached = spoken.filter { it.second == "Sei alla tappa intermedia." }
            assertEquals("at $speed km/h", 1, reached.size)
            assertTrue(reached.single().first <= maxOf(20.0, speed / 3.6 * 1.5))
            assertTrue(spoken.filterNot { it in reached }.all { it.second.startsWith("Tra ") })
        }
        planner.reset()
        assertEquals("Tra 100 metri arriverai alla tappa intermedia.", say(update(104.0, "waypoint"), 60f))
    }

    @Test
    fun `short mode speaks imminent prompts only and mute none`() {
        assertNull(say(update(500.0), 50f, VoiceGuidanceMode.ALERTS_ONLY))
        assertEquals("Gira a destra su Via Roma.", say(update(60.0), 50f, VoiceGuidanceMode.ALERTS_ONLY))
        assertNull(say(update(60.0, stepIndex = 2), 50f, VoiceGuidanceMode.MUTED))
    }

    @Test
    fun `a prompt the voice refused stays due and arrival is spoken once`() {
        assertEquals(
            planner.next(update(60.0), 50f, VoiceGuidanceMode.FULL_VOICE),
            planner.next(update(60.0), 50f, VoiceGuidanceMode.FULL_VOICE),
        )
        assertEquals("Sei arrivato a destinazione sulla destra.", say(update(10.0, "arrive", arrived = true), 10f))
        assertNull(say(update(5.0, "arrive", arrived = true), 10f))
    }
}
