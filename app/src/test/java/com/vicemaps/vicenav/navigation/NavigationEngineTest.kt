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
                lanes = emptyList(),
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
                lanes = listOf(
                    LaneInfo(listOf("left"), valid = false),
                    LaneInfo(listOf("right"), valid = true),
                ),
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
        assertEquals(2, midNorth.lanes.size) // taken from the upcoming maneuver step
        assertFalse(midNorth.arrived)
        assertFalse(midNorth.rerouteRequired)
        assertTrue(midNorth.passedTailCoordinates.size >= 2)
        assertTrue(midNorth.remainingRouteCoordinates.size >= 2)

        // Past the corner on the east leg (index 23): must advance to final arrive step,
        // and must NOT leak the previous turn's lanes.
        val pastCorner = engine.onLocationUpdate(vehicleAt(route.coordinates[23]), nowMillis = 2_000L)
        assertEquals(2, pastCorner.currentStepIndex)
        assertEquals("arrive", pastCorner.currentStep.maneuverType)
        assertTrue(pastCorner.lanes.isEmpty())
        assertTrue(pastCorner.remainingDistanceMeters in 300.0..380.0)
    }

    @Test
    fun `detects arrival within 40 meters on final step and avoids rerouting near destination`() {
        val route = buildLRoute()
        val engine = NavigationEngine(route)

        // Move past the corner first so we are on the final step.
        engine.onLocationUpdate(vehicleAt(route.coordinates[25]), nowMillis = 1_000L)
        // Arrive ~35 m before destination (index 38 -> ~40 m, index 39 -> ~20 m).
        val arrivedUpdate = engine.onLocationUpdate(vehicleAt(route.coordinates[39]), nowMillis = 2_000L)
        assertTrue(arrivedUpdate.arrived)
        assertFalse(arrivedUpdate.rerouteRequired)

        // Slightly past the endpoint (off-line within 60 m): still arrives instead of rerouting.
        val engine2 = NavigationEngine(route)
        engine2.onLocationUpdate(vehicleAt(route.coordinates[25]), nowMillis = 1_000L)
        val overshot = GeoPoint(route.coordinates.last().lat, route.coordinates.last().lon + 0.0003)
        val overshotUpdate = engine2.onLocationUpdate(vehicleAt(overshot), nowMillis = 2_000L)
        assertTrue(overshotUpdate.arrived)
        assertFalse(overshotUpdate.rerouteRequired)
    }

    @Test
    fun `tracks passed intermediate waypoints and resets count on replaceRoute`() {
        val coords = buildList {
            for (i in 0..10) add(GeoPoint(25.7700 + i * 0.00018, -80.1400))
            for (i in 1..10) add(GeoPoint(25.7718 + i * 0.00018, -80.1400))
        }
        val steps = listOf(
            RouteStep(0, 200.0, 20.0, "A", "", "depart", null, coords.first(), null, emptyList(), 0),
            RouteStep(1, 0.0, 0.0, "Stop 1", "", "waypoint", null, coords[10], null, emptyList(), 10),
            RouteStep(2, 200.0, 20.0, "B", "", "depart", null, coords[10], null, emptyList(), 10),
            RouteStep(3, 0.0, 0.0, "End", "", "arrive", null, coords.last(), null, emptyList(), coords.lastIndex),
        )
        val route = RouteResult(coords, 400.0, 40.0, steps, "End", coords.last())
        val engine = NavigationEngine(route)

        assertEquals(0, engine.passedWaypointCount)
        engine.onLocationUpdate(vehicleAt(coords[5]), nowMillis = 1_000L)
        assertEquals(0, engine.passedWaypointCount)

        engine.onLocationUpdate(vehicleAt(coords[14]), nowMillis = 2_000L)
        assertEquals(1, engine.passedWaypointCount)

        engine.replaceRoute(route, nowMillis = 3_000L)
        assertEquals(0, engine.passedWaypointCount)
    }

    @Test
    fun `estimates remaining duration from per step durations instead of distance ratio`() {
        // First half: 200 m walk (180 s); second half: 200 m train (20 s).
        val coords = listOf(
            GeoPoint(25.7700, -80.1400),
            GeoPoint(25.7709, -80.1400),
            GeoPoint(25.7718, -80.1400),
            GeoPoint(25.7727, -80.1400),
            GeoPoint(25.7736, -80.1400),
        )
        val steps = listOf(
            RouteStep(0, 0.0, 0.0, "", "", "depart", null, coords[0], null, emptyList(), 0),
            RouteStep(1, 200.0, 180.0, "Stop", "", "walk", null, coords[0], null, emptyList(), 0),
            RouteStep(2, 200.0, 20.0, "M1", "", "transit", null, coords[2], null, emptyList(), 2),
            RouteStep(3, 0.0, 0.0, "End", "", "arrive", null, coords[4], null, emptyList(), 4),
        )
        val route = RouteResult(coords, 400.0, 200.0, steps, "End", coords.last())
        val engine = NavigationEngine(route)

        // Halfway through the walk leg (index 1): ~90 s walk left + 20 s train = ~110 s.
        val midWalk = engine.onLocationUpdate(vehicleAt(coords[1]), nowMillis = 1_000L)
        assertEquals(110.0, midWalk.remainingDurationSeconds, 5.0)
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

        // Second failure backs off to 16s (until t = 32s).
        engine.onRerouteFailed(nowMillis = 16_000L)
        assertFalse(engine.onLocationUpdate(vehicleAt(offPoint), nowMillis = 30_000L).rerouteRequired)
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

    /** Drives north on one road for [legMeters], turns round at [turnType] and comes back. */
    private fun outAndBackRoute(segmentMeters: Double, turnType: String, legMeters: Double = 600.0): RouteResult {
        val perLeg = (legMeters / segmentMeters).toInt()
        val outbound = List(perLeg + 1) { i -> pointNorth(i * segmentMeters) }
        val coords = outbound + outbound.dropLast(1).reversed()
        val steps = listOf(
            RouteStep(0, legMeters, 60.0, "Via Roma", "", "depart", null, coords.first(), null, emptyList(), 0),
            RouteStep(1, legMeters, 60.0, "Bar Sport", "", turnType, "uturn", coords[perLeg], null, emptyList(), perLeg),
            RouteStep(2, 0.0, 0.0, "End", "", "arrive", null, coords.last(), null, emptyList(), coords.lastIndex),
        )
        return RouteResult(coords, 2 * legMeters, 120.0, steps, "End", coords.last())
    }

    private fun pointNorth(meters: Double, eastMeters: Double = 0.0) =
        GeoPoint(45.0 + meters / 111_320.0, 7.6 + eastMeters / (111_320.0 * Math.cos(Math.toRadians(45.0))))

    private fun fix(point: GeoPoint, bearing: Float, speedKmh: Float = 43f, accuracy: Float = 5f) =
        VehicleState(point.lat, point.lon, speedKmh, bearing, accuracy, 0L)

    @Test
    fun `turnaround on an out and back road is not consumed before it is reached`() {
        for (segment in listOf(15.0, 40.0, 100.0)) {
            for (type in listOf("waypoint", "turn")) {
                for (speed in listOf(43f, 6f)) {
                    val leg = segment * 6 * (100.0 / segment).toInt() // multiple of the segment length
                    val engine = NavigationEngine(outAndBackRoute(segment, type, leg))
                    val stops = if (type == "waypoint") 1 else 0
                    var now = 0L
                    var i = 0
                    var driven = 0.0
                    while (driven < leg - 12.0) {
                        val side = if (i % 2 == 0) 3.0 else -2.0 // GPS noise across the road
                        val update = engine.onLocationUpdate(fix(pointNorth(driven, side), 0f, speed), now)
                        assertEquals("$type every $segment m, at $driven m", 1, update.currentStepIndex)
                        assertEquals(leg - driven, update.distanceToNextManeuverMeters, 1.0)
                        assertEquals(0, engine.passedWaypointCount)
                        i++
                        now += 1_000L
                        driven += 12.0
                    }
                    // Turn round at the end, then back on the same road.
                    engine.onLocationUpdate(fix(pointNorth(leg), 90f, 4f), now)
                    var back = 24.0
                    while (back < leg - 60.0) {
                        now += 1_000L
                        val update = engine.onLocationUpdate(fix(pointNorth(leg - back, 2.0), 180f, speed), now)
                        assertEquals("$type every $segment m, $back m back", 2, update.currentStepIndex)
                        assertEquals(leg - back, update.remainingDistanceMeters, 1.0)
                        assertFalse(update.arrived)
                        back += 12.0
                    }
                    assertEquals(stops, engine.passedWaypointCount)
                }
            }
        }
    }

    @Test
    fun `standing still with noisy fixes before a turnaround keeps the outbound leg`() {
        val engine = NavigationEngine(outAndBackRoute(20.0, "waypoint"))
        listOf(500.0, 520.0, 540.0, 534.0, 541.0, 530.0, 538.0).forEachIndexed { i, meters ->
            val update = engine.onLocationUpdate(fix(pointNorth(meters), 0f, speedKmh = 0f), i * 1_000L)
            assertEquals(1, update.currentStepIndex)
            assertEquals(meters, update.alongMeters, 1.0)
        }
        assertEquals(0, engine.passedWaypointCount)
    }

    /** 2 km north, 80 m east, 2 km back south: two carriageways far apart along the route. */
    private fun parallelRoute(): RouteResult {
        val coords = List(101) { i -> pointNorth(i * 20.0) } + List(101) { i -> pointNorth(2_000.0 - i * 20.0, 80.0) }
        val steps = listOf(
            RouteStep(0, 2_000.0, 120.0, "Corso Nord", "", "depart", null, coords[0], null, emptyList(), 0),
            RouteStep(1, 0.0, 0.0, "Tappa", "", "waypoint", null, coords[60], null, emptyList(), 60),
            RouteStep(2, 1_000.0, 60.0, "Corso Sud", "", "turn", "right", coords[101], null, emptyList(), 101),
            RouteStep(3, 0.0, 0.0, "End", "", "arrive", null, coords.last(), null, emptyList(), coords.lastIndex),
        )
        return RouteResult(coords, 4_080.0, 180.0, steps, "End", coords.last())
    }

    @Test
    fun `a single off line fix near a later part of the route does not jump there`() {
        val engine = NavigationEngine(parallelRoute())
        engine.onLocationUpdate(fix(pointNorth(300.0), 0f), 1_000L)
        // Petrol station 45 m from the road, 35 m from the return carriageway.
        val station = engine.onLocationUpdate(fix(pointNorth(320.0, 45.0), 0f, speedKmh = 5f), 2_000L)
        assertEquals(1, station.currentStepIndex)
        assertEquals(0, engine.passedWaypointCount)
        val back = engine.onLocationUpdate(fix(pointNorth(340.0), 0f), 3_000L)
        assertEquals(1, back.currentStepIndex)
        assertEquals(340.0, back.alongMeters, 1.0)

        // Heading north next to the southbound carriageway: never a match, however long it lasts.
        repeat(3) { i ->
            val update = engine.onLocationUpdate(fix(pointNorth(360.0 + i * 12.0, 50.0), 0f), 4_000L + i * 1_000L)
            assertEquals(1, update.currentStepIndex)
        }
    }

    @Test
    fun `two consistent fixes on a later part of the route are accepted`() {
        val engine = NavigationEngine(parallelRoute())
        engine.onLocationUpdate(fix(pointNorth(300.0), 0f), 1_000L)
        assertEquals(1, engine.onLocationUpdate(fix(pointNorth(300.0, 80.0), 180f), 2_000L).currentStepIndex)
        val second = engine.onLocationUpdate(fix(pointNorth(288.0, 80.0), 180f), 3_000L)
        assertEquals(3, second.currentStepIndex)
        assertEquals(288.0, second.remainingDistanceMeters, 5.0)
    }

    @Test
    fun `guidance can start in the middle of the route`() {
        val engine = NavigationEngine(parallelRoute())
        val update = engine.onLocationUpdate(fix(pointNorth(1_000.0, 80.0), 180f), 1_000L)
        assertEquals(1_000.0, update.remainingDistanceMeters, 5.0)
    }

    @Test
    fun `inaccurate fixes keep the last progress and never arrive or reroute`() {
        val engine = NavigationEngine(parallelRoute())
        engine.onLocationUpdate(fix(pointNorth(300.0), 0f), 1_000L)
        repeat(5) { i ->
            val update = engine.onLocationUpdate(fix(pointNorth(0.0, 80.0), 180f, accuracy = 300f), 2_000L + i * 2_000L)
            assertEquals(1, update.currentStepIndex)
            assertEquals(300.0, update.alongMeters, 1.0)
            assertFalse(update.arrived)
            assertFalse(update.rerouteRequired)
        }
        assertEquals(312.0, engine.onLocationUpdate(fix(pointNorth(312.0), 0f), 20_000L).alongMeters, 1.0)
    }

    @Test
    fun `an accurate fix restarts the off route timer after returning to the road`() {
        val route = buildLRoute()
        val engine = NavigationEngine(route)
        val off = GeoPoint(route.coordinates[5].lat, route.coordinates[5].lon - 0.0008)
        assertFalse(engine.onLocationUpdate(vehicleAt(off), 1_000L).rerouteRequired)
        assertFalse(engine.onLocationUpdate(vehicleAt(route.coordinates[5]), 2_000L).rerouteRequired)
        assertFalse(engine.onLocationUpdate(vehicleAt(off), 3_000L).rerouteRequired)
        assertFalse(engine.onLocationUpdate(vehicleAt(off), 5_000L).rerouteRequired)
        assertTrue(engine.onLocationUpdate(vehicleAt(off), 6_000L).rerouteRequired)
    }

    @Test
    fun `being beside the end of the route is not an arrival`() {
        val route = buildLRoute()
        val engine = NavigationEngine(route)
        engine.onLocationUpdate(vehicleAt(route.coordinates[35]), nowMillis = 1_000L)
        // 300 m north of the last vertex, on another road.
        val end = route.coordinates.last()
        val beside = GeoPoint(end.lat + 300.0 / 111_320.0, end.lon)
        assertFalse(engine.onLocationUpdate(vehicleAt(beside), nowMillis = 2_000L).arrived)
        val later = engine.onLocationUpdate(vehicleAt(beside), nowMillis = 5_000L)
        assertFalse(later.arrived)
        assertTrue(later.rerouteRequired)
    }

    @Test
    fun `current road is the one being driven and not the one after the maneuver`() {
        val route = buildLRoute()
        val engine = NavigationEngine(route)
        val before = engine.onLocationUpdate(vehicleAt(route.coordinates[5]), nowMillis = 1_000L)
        assertEquals("Alton Road", before.currentRoad)
        assertEquals("15th Street", before.currentStep.displayRoad)
        val after = engine.onLocationUpdate(vehicleAt(route.coordinates[25]), nowMillis = 2_000L)
        assertEquals("15th Street", after.currentRoad)

        // The name of a stop is not a road.
        val stopEngine = NavigationEngine(parallelRoute())
        assertEquals("", stopEngine.onLocationUpdate(fix(pointNorth(1_300.0), 0f), 1_000L).currentRoad)
    }
}
