package com.vicemaps.vicenav.ui.drive

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.search.PlaceSuggestion
import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationStopMergeTest {
    private fun place(id: String, lat: Double = 25.78, lon: Double = -80.13) = PlaceSuggestion(
        id = id,
        title = id,
        subtitle = "Miami Beach",
        location = GeoPoint(lat, lon),
    )

    @Test
    fun `prepends new stop and drops only already-passed stops`() {
        val merged = DriveViewModel.mergeNavigationStops(
            existingStops = listOf(place("old-passed"), place("still-ahead")),
            passedWaypointCount = 1,
            newStop = place("new-stop"),
            destinationId = "dest",
        )
        assertEquals(listOf("new-stop", "still-ahead"), merged.map { it.id })
    }

    @Test
    fun `does not duplicate destination or active stops`() {
        val existing = listOf(place("stop-a"), place("stop-b"))
        assertEquals(
            listOf("stop-a", "stop-b"),
            DriveViewModel.mergeNavigationStops(existing, 0, place("dest"), "dest").map { it.id },
        )
        assertEquals(
            listOf("stop-b"),
            DriveViewModel.mergeNavigationStops(existing, 1, place("stop-b"), "dest").map { it.id },
        )
    }

    @Test
    fun `negative passed count is clamped to zero`() {
        val merged = DriveViewModel.mergeNavigationStops(
            existingStops = listOf(place("stop-a")),
            passedWaypointCount = -2,
            newStop = place("new-stop"),
            destinationId = "dest",
        )
        assertEquals(listOf("new-stop", "stop-a"), merged.map { it.id })
    }
}
