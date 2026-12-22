package com.vicemaps.vicenav.map

import com.vicemaps.vicenav.core.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteGeometryTest {
    // ~1 km straight north, then ~1 km back south on the same street (out and back).
    private val north = GeoPoint(25.7900, -80.1400)
    private val south = GeoPoint(25.7810, -80.1400)
    private val outAndBack = RouteGeometry(listOf(south, north, south), closed = false)

    @Test
    fun `open slice is clamped to the route ends`() {
        val slice = outAndBack.slice(-50.0, 100.0)

        assertEquals(south, slice.first())
        assertEquals(2, slice.size)
        val total = outAndBack.totalLengthMeters
        val tail = outAndBack.slice(total - 10.0, 500.0)
        assertEquals(south.lat, tail.last().lat, 1e-9)
    }

    @Test
    fun `hint keeps progress on the current leg of an out and back route`() {
        val half = outAndBack.totalLengthMeters / 2
        val point = outAndBack.pointAt(half + 200.0) // on the way back, 200 m after the turn

        val withoutHint = outAndBack.project(point.lat, point.lon).alongMeters
        val withHint = outAndBack.project(point.lat, point.lon, hintMeters = half + 150.0).alongMeters

        assertTrue("global match picks the outbound leg ($withoutHint)", withoutHint < half)
        assertEquals(half + 200.0, withHint, 1.0)
    }

    @Test
    fun `hinted and global projections find any position of a long route`() {
        val route = RouteGeometry(List(200) { i -> GeoPoint(45.0 + i * 0.001, 7.6 + (i % 2) * 0.0005) }, closed = false)
        for (meters in listOf(0.0, 1.0, 5_000.0, 12_345.0, route.totalLengthMeters)) {
            val point = route.pointAt(meters)
            assertEquals(meters, route.project(point.lat, point.lon).alongMeters, 0.5)
            assertEquals(meters, route.project(point.lat, point.lon, hintMeters = meters + 20.0).alongMeters, 0.5)
            // A hint past the end or far away falls back to the whole route.
            assertEquals(meters, route.project(point.lat, point.lon, hintMeters = route.totalLengthMeters + 900.0).alongMeters, 0.5)
        }
        assertEquals(route.totalLengthMeters, route.metersAt(199), 0.0)
    }

    @Test
    fun `closed slice wraps across the loop end`() {
        val square = listOf(
            GeoPoint(0.0, 0.0),
            GeoPoint(0.001, 0.0),
            GeoPoint(0.001, 0.001),
            GeoPoint(0.0, 0.001),
            GeoPoint(0.0, 0.0),
        )
        val loop = RouteGeometry(square, closed = true)
        val side = loop.totalLengthMeters / 4

        val slice = loop.slice(3.5 * side, side)

        // Starts halfway along the last side and ends halfway along the first one.
        assertEquals(0.0005, slice.last().lat, 1e-6)
        assertTrue(slice.contains(GeoPoint(0.0, 0.0)))
    }
}
