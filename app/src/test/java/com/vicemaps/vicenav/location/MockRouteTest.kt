package com.vicemaps.vicenav.location

import com.vicemaps.vicenav.core.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MockRouteTest {
    // 400 m north, then a right-angle turn and 400 m east, sampled every ~20 m like OSRM output.
    private val lShape: List<GeoPoint> = buildList {
        for (i in 0..20) add(GeoPoint(25.7700 + i * 0.00018, -80.1400))
        for (i in 1..20) add(GeoPoint(25.7736, -80.1400 + i * 0.0002))
    }

    @Test
    fun `right angle bend gets a low corner speed`() {
        val route = MockRoute.fromPath(lShape, distanceMeters = 800.0, durationSeconds = 72.0)

        assertFalse(route.loop)
        val corner = route.turns.minByOrNull { it.speedKmh }!!
        assertTrue("corner speed ${corner.speedKmh}", corner.speedKmh <= 22f)
        assertEquals(400.0, corner.distanceMeters, 25.0)
        // Straight parts are not slowed down.
        assertTrue(route.turns.all { it.distanceMeters in 360.0..440.0 })
    }

    @Test
    fun `cruise speed follows the service estimate`() {
        // 800 m in 72 s = 40 km/h average -> 54 km/h cruise with headroom.
        val route = MockRoute.fromPath(lShape, distanceMeters = 800.0, durationSeconds = 72.0)

        assertEquals(54f, route.cruiseSpeedKmh(0.5), 0.5f)
    }

    @Test
    fun `open route samples clamp at the destination`() {
        val route = MockRoute.fromPath(lShape, distanceMeters = 800.0, durationSeconds = 72.0)

        val end = route.sampleAt(route.totalLengthMeters + 100.0)
        assertEquals(lShape.last().lat, end.lat, 1e-9)
        assertEquals(lShape.last().lon, end.lon, 1e-9)
        assertEquals(90f, end.bearingDeg, 1f)
    }
}
