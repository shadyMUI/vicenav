package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.routing.model.RouteResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FasterRouteDeciderTest {
    // 100 km straight north.
    private val current = List(901) { i -> GeoPoint(45.0 + i * 0.001, 7.6) }

    /** [current] moved to longitude [lon] between two vertices. */
    private fun detour(range: IntRange, lon: Double, seconds: Double) = RouteResult(
        coordinates = current.mapIndexed { i, p -> if (i in range) p.copy(lon = lon) else p },
        totalDistanceMeters = 101_000.0,
        totalDurationSeconds = seconds,
    )

    @Test
    fun `a local bypass on a long trip is offered`() {
        // 12 km out of 100 on another road, 10 minutes saved.
        assertEquals(600, FasterRouteDecider.savingSeconds(4_200.0, current, detour(400..508, lon = 7.61, seconds = 3_600.0)))
    }

    @Test
    fun `a route that differs by a few hundred meters is not offered`() {
        assertNull(FasterRouteDecider.savingSeconds(4_200.0, current, detour(400..404, lon = 7.601, seconds = 3_600.0)))
    }
}
