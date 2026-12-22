package com.vicemaps.vicenav.location

import com.vicemaps.vicenav.core.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MockRouteLookupTest {
    private fun route(points: List<GeoPoint>) = MockRoute.fromPath(points, 1_000.0, 60.0)

    @Test
    fun `repeated points never give a meaningless bearing`() {
        val north = GeoPoint(45.0, 9.0)
        val middle = GeoPoint(45.001, 9.0)
        val east = GeoPoint(45.001, 9.002)
        val route = route(listOf(north, north, middle, middle, middle, east, east))
        assertEquals(0f, route.sampleAt(0.0).bearingDeg, 0.1f)
        assertEquals(90f, route.sampleAt(north.distanceTo(middle) + 1.0).bearingDeg, 0.5f)
        assertEquals(90f, route.sampleAt(1e9).bearingDeg, 0.5f)
        assertEquals(9.002, route.sampleAt(1e9).lon, 1e-9)
    }

    @Test
    fun `position advances regularly along a long route`() {
        val points = List(40_000) { GeoPoint(45.0 + it * 0.0001, 9.0) }
        val route = route(points)
        val total = route.totalLengthMeters
        var last = -1.0
        for (i in 0..100) {
            val lat = route.sampleAt(total * i / 100).lat
            assertTrue(lat > last)
            assertEquals(45.0 + 39_999 * 0.0001 * i / 100, lat, 1e-6)
            last = lat
        }
    }
}
