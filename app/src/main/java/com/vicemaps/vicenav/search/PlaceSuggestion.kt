package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.core.model.GeoPoint

/**
 * One autocomplete result.
 *
 * @property title place or street name (first row)
 * @property subtitle city, province/state (second row), may be empty
 * @property distanceMeters straight-line distance from the bias point, when one was given
 * @property iconId map POI icon of the place when known (results read from the map tiles)
 * @property openingHours OSM opening hours text, filled in after the search for the top results
 * @property isSettlement true for a city, town or village (a geocoder result), which ranks above
 *   a shop or a stop with exactly the same name
 */
data class PlaceSuggestion(
    val id: String,
    val title: String,
    val subtitle: String,
    val location: GeoPoint,
    val distanceMeters: Double? = null,
    val iconId: String? = null,
    /** OpenStreetMap `opening_hours` when looked up (see [OpeningHours]). */
    val openingHours: String? = null,
    val isSettlement: Boolean = false,
)
