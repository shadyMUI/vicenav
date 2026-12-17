package com.vicemaps.vicenav.navigation

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.core.model.VehicleState
import com.vicemaps.vicenav.routing.model.LaneInfo
import com.vicemaps.vicenav.routing.model.RouteResult
import com.vicemaps.vicenav.routing.model.RouteStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationEngineTest {

    // L-shaped route: 400 m north (0 -> 20), then 400 m east (20 -> 40).
    private fun buildLRoute(): RouteResult {
        val coords = buildList {
            for (i in 0..20) add(GeoPoint(25.7700 + i * 0.00018, -80.1400))
            for (i in 1..20) add(GeoPoint(25.7736, -80.1400 + i * 0.0002))
        }
        val steps = listOf(
            RouteStep(
                index = 0,
                distanceMeters = 400.0,
                durationSeconds = 40.0,
                roadName = "Alton Road",
                roadRef = "",
                maneuverType = "depart",
                maneuverModifier = "straight",
                maneuverLocation = coords.first(),
                roundaboutExit = null,
                lanes = listOf(
                    LaneInfo(listOf("left"), valid = false),
                    LaneInfo(listOf("right"), valid = true),
                ),
                geometryStartIndex = 0,
            ),
            RouteStep(
                index = 1,
                distanceMeters = 400.0,
                durationSeconds = 40.0,
                roadName = "15th Street",
                roadRef = "",
                maneuverType = "turn",
                maneuverModifier = "right",
                maneuverLocation = coords[20],
                roundaboutExit = null,
                lanes = emptyList(),
                geometryStartIndex = 20,
            ),
            RouteStep(
                index = 2,
                distanceMeters = 0.0,
                durationSeconds = 0.0,
                roadName = "Ocean Drive",
                roadRef = "",
                maneuverType = "arrive",
                maneuverModifier = null,
                maneuverLocation = coords.last(),
                roundaboutExit = null,
                lanes = emptyList(),
                geometryStartIndex = coords.lastIndex,
            ),
        )
        return RouteResult(
            coordinates = coords,
            totalDistanceMeters = 800.0,
            totalDurationSeconds = 80.0,
            steps = steps,
            destinationName = "Ocean Drive",
            destinationLocation = coords.last(),
        )
    }

    private fun vehicleAt(point: GeoPoint, accuracy: Float = 5f) = VehicleState(
        lat = point.lat,
        lon = point.lon,
        speedKmh = 40f,
        bearing = 0f,
        accuracy = accuracy,
        timestamp = 0L,
    )

    @Test
    fun `projects position computes distance to next turn and advances step after turn`() {
        val route = buildLRoute()
        val engine = NavigationEngine(route)

        // Halfway up the north leg (index 10): ~200 m to the right turn at index 20.
        val midNorth = engine.onLocationUpdate(vehicleAt(route.coordinates[10]), nowMillis = 1_000L)
        assertEquals(1, midNorth.currentStepIndex)
        assertEquals("turn", midNorth.currentStep.maneuverType)
        assertEquals(200.0, midNorth.distanceToNextManeuverMeters, 15.0)
        assertEquals(2, midNorth.lanes.size) // pulled from preceding step's intersection
        assertFalse(midNorth.arrived)
        assertFalse(midNorth.rerouteRequired)
        assertTrue(midNorth.passedTailCoordinates.size >= 2)
        assertTrue(midNorth.remainingRouteCoordinates.size >= 2)

        // Past the corner on the east leg (index 23): must advance to final arrive step.
        val pastCorner = engine.onLocationUpdate(vehicleAt(route.coordinates[23]), nowMillis = 2_000L)
        assertEquals(2, pastCorner.currentStepIndex)
        assertEquals("arrive", pastCorner.currentStep.maneuverType)
        assertTrue(pastCorner.remainingDistanceMeters in 300.0..380.0)
    }

    @Test
    fun `detects arrival within 25 meters on final step`() {
        val route = buildLRoute()
        val engine = NavigationEngine(route)

        // Move past the corner first so we are on the final step.
        engine.onLocationUpdate(vehicleAt(route.coordinates[25]), nowMillis = 1_000L)
        // Arrive 10 m before destination (index 39 -> ~20 m away).
        val arrivedUpdate = engine.onLocationUpdate(vehicleAt(route.coordinates[39]), nowMillis = 2_000L)
        assertTrue(arrivedUpdate.arrived)
        assertFalse(arrivedUpdate.rerouteRequired)
    }

    @Test
    fun `triggers off route reroute after 3 seconds beyond 40 meters and enforces 8 second cooldown`() {
        val route = buildLRoute()
        val engine = NavigationEngine(route)

        // Point shifted ~80 m west of Alton Road.
        val offPoint = GeoPoint(route.coordinates[5].lat, route.coordinates[5].lon - 0.0008)

        // t = 1s: start off-route timer -> no trigger yet.
        assertFalse(engine.onLocationUpdate(vehicleAt(offPoint), nowMillis = 1_000L).rerouteRequired)
        // t = 3s (2s elapsed): still < 3s -> no trigger.
        assertFalse(engine.onLocationUpdate(vehicleAt(offPoint), nowMillis = 3_000L).rerouteRequired)
        // t = 4s (3s continuous off-route): must trigger reroute!
        assertTrue(engine.onLocationUpdate(vehicleAt(offPoint), nowMillis = 4_000L).rerouteRequired)
        // While reroute is in flight, must NOT spam duplicate reroute triggers.
        assertFalse(engine.onLocationUpdate(vehicleAt(offPoint), nowMillis = 5_000L).rerouteRequired)

        // Mark failure at t = 5s -> 8s cooldown until t = 13s.
        engine.onRerouteFailed(nowMillis = 5_000L)
        assertFalse(engine.onLocationUpdate(vehicleAt(offPoint), nowMillis = 10_000L).rerouteRequired)
        // After cooldown expires (t = 13s), needs another 3s continuous off-route (13s -> 16s).
        assertFalse(engine.onLocationUpdate(vehicleAt(offPoint), nowMillis = 13_000L).rerouteRequired)
        assertTrue(engine.onLocationUpdate(vehicleAt(offPoint), nowMillis = 16_000L).rerouteRequired)
    }

    @Test
    fun `returning on route cancels off route timer and signals backOnRoute`() {
        val route = buildLRoute()
        val engine = NavigationEngine(route)
        val offPoint = GeoPoint(route.coordinates[5].lat, route.coordinates[5].lon - 0.0008)

        // Trigger reroute at t = 4s.
        engine.onLocationUpdate(vehicleAt(offPoint), nowMillis = 1_000L)
        assertTrue(engine.onLocationUpdate(vehicleAt(offPoint), nowMillis = 4_000L).rerouteRequired)

        // Driver gets back on route while reroute is in flight.
        val rejoined = engine.onLocationUpdate(vehicleAt(route.coordinates[6]), nowMillis = 5_000L)
        assertTrue(rejoined.backOnRoute)
        assertFalse(rejoined.rerouteRequired)
    }
}
