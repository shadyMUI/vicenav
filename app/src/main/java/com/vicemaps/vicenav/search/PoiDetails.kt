package com.vicemaps.vicenav.search

/**
 * Extra content shown in the POI card: OpenStreetMap contact tags, a nearby Wikipedia article,
 * photos from Wikimedia Commons or Panoramax and open reviews from Mangrove.
 */
data class PoiDetails(
    val phone: String? = null,
    val website: String? = null,
    val openingHours: String? = null,
    val address: String? = null,
    val article: PoiArticle? = null,
    val photos: List<PoiPhoto> = emptyList(),
    val reviews: List<PoiReview> = emptyList(),
) {
    val isEmpty: Boolean
        get() = phone.isNullOrBlank() && website.isNullOrBlank() && openingHours.isNullOrBlank() &&
            address.isNullOrBlank() && article == null && photos.isEmpty() && reviews.isEmpty()

    /** Fills missing fields with [other] while keeping the OSM contact data when present. */
    fun merge(other: PoiDetails): PoiDetails = PoiDetails(
        phone = phone ?: other.phone,
        website = website ?: other.website,
        openingHours = openingHours ?: other.openingHours,
        address = address ?: other.address,
        article = article ?: other.article,
        photos = if (photos.isNotEmpty()) photos else other.photos,
        reviews = if (reviews.isNotEmpty()) reviews else other.reviews,
    )
}

/** Short summary of the nearest Italian Wikipedia article, when one exists. */
data class PoiArticle(
    val title: String,
    val description: String? = null,
    val extract: String,
    val pageUrl: String? = null,
    val thumbnailUrl: String? = null,
)

/** Where a POI photo comes from, with the attribution label shown under the photo strip. */
enum class PoiPhotoSource(val label: String) {
    WIKIMEDIA_COMMONS("Wikimedia Commons"),
    PANORAMAX("Panoramax"),
}

/** A photo near the POI, hosted on Wikimedia Commons or Panoramax. */
data class PoiPhoto(
    val thumbUrl: String,
    val pageUrl: String? = null,
    val source: PoiPhotoSource = PoiPhotoSource.WIKIMEDIA_COMMONS,
)

/** A single open review (Mangrove) with a 0..5 star rating. */
data class PoiReview(
    val author: String? = null,
    val rating: Float? = null,
    val opinion: String,
    val timestampSeconds: Long = 0,
)
