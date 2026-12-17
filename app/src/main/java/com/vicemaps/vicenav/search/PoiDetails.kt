package com.vicemaps.vicenav.search

/** Extra place information read from OpenStreetMap tags, when the element has them. */
data class PoiDetails(
    val phone: String? = null,
    val website: String? = null,
    val openingHours: String? = null,
) {
    val isEmpty: Boolean
        get() = phone.isNullOrBlank() && website.isNullOrBlank() && openingHours.isNullOrBlank()
}
