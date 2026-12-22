package com.vicemaps.vicenav.ui.drive

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.search.PlaceSuggestion
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchMergeTest {
    private fun remote(id: String, title: String, km: Double, settlement: Boolean = false) = PlaceSuggestion(
        id = id,
        title = title,
        subtitle = "",
        location = GeoPoint(45.0 + km / 111.0, 9.0),
        distanceMeters = km * 1_000.0,
        isSettlement = settlement,
    )

    private fun merge(query: String, vararg places: PlaceSuggestion) =
        DriveViewModel.mergeTextSearchResults(query, emptyList(), places.toList(), null).map { it.id }

    @Test
    fun `a far city still comes before a nearby stop with its name`() {
        assertEquals(
            listOf("city", "stop"),
            merge("Trento", remote("stop", "Trento", 0.4), remote("city", "Trento", 180.0, settlement = true)),
        )
    }

    @Test
    fun `the nearest branch of a chain comes first even if the geocoder lists a far one`() {
        assertEquals(
            listOf("near", "far"),
            merge("Esselunga", remote("far", "Esselunga", 25.0), remote("near", "Esselunga", 1.0)),
        )
    }
}
