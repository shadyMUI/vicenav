package com.vicemaps.vicenav.ui.drive

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.search.PlaceSuggestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuidancePlanTest {
    /** About 22 km due north. */
    private val road = (0..200).map { GeoPoint(45.0 + it * 0.001, 9.0) }

    private fun place(id: String, lat: Double, lon: Double) = PlaceSuggestion(
        id = id,
        title = id,
        subtitle = "",
        location = GeoPoint(lat, lon),
        distanceMeters = null,
    )

    @Test
    fun `lookahead point is on the road at the requested distance`() {
        val ahead = DriveViewModel.lookaheadPoint(road, 2_000.0)
        assertEquals(2_000.0, road.first().distanceTo(ahead), 15.0)
    }

    @Test
    fun `lookahead on a short road stops half way`() {
        val short = road.take(11)
        val ahead = DriveViewModel.lookaheadPoint(short, 2_000.0)
        assertEquals(short.first().distanceTo(short.last()) / 2, short.first().distanceTo(ahead), 10.0)
    }

    @Test
    fun `stops along the route come in driving order and places behind or far come last`() {
        val behind = place("behind", 44.98, 9.0)
        val near = place("near", 45.01, 9.001)
        val farther = place("farther", 45.1, 9.0)
        val offRoad = place("offroad", 45.02, 9.05)
        val sorted = DriveViewModel.sortAlongRoute(listOf(offRoad, farther, behind, near, near), road)
        assertEquals(listOf("near", "farther"), sorted.take(2).map { it.id })
        assertTrue(sorted.drop(2).map { it.id }.containsAll(listOf("behind", "offroad")))
        assertEquals(4, sorted.size)
    }
}
