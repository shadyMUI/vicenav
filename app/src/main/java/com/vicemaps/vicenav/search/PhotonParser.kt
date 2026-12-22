package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.core.model.GeoPoint
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Parses Photon (komoot) GeoJSON answers into [PlaceSuggestion]s. Features without a usable
 * name or coordinate are skipped instead of failing the whole response.
 */
object PhotonParser {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    fun parse(body: String, near: GeoPoint? = null): List<PlaceSuggestion> {
        val response = json.decodeFromString<PhotonResponse>(body)
        return response.features.mapNotNull { feature -> feature.toSuggestion(near) }
            .distinctBy { it.title to it.subtitle }
    }

    private fun PhotonFeature.toSuggestion(near: GeoPoint?): PlaceSuggestion? {
        val coordinates = geometry?.coordinates ?: return null
        if (coordinates.size < 2) return null
        val location = GeoPoint(lat = coordinates[1], lon = coordinates[0])
        val p = properties
        val streetLine = listOfNotNull(p.street, p.housenumber).joinToString(" ").ifBlank { null }
        val title = p.name?.takeIf { it.isNotBlank() } ?: streetLine ?: p.city ?: return null

        val place = p.city ?: p.locality ?: p.district ?: p.county
        val region = p.state ?: p.country
        val subtitle = listOfNotNull(
            streetLine?.takeIf { p.name != null },
            place,
            region,
        )
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(title, ignoreCase = true) }
            .distinct()
            .joinToString(", ")

        return PlaceSuggestion(
            id = "${p.osmType ?: "X"}${p.osmId ?: "${location.lat},${location.lon}"}",
            title = title,
            subtitle = subtitle,
            location = location,
            distanceMeters = near?.distanceTo(location),
            isSettlement = p.type in SETTLEMENT_VALUES || (p.osmKey == "place" && p.osmValue in SETTLEMENT_VALUES),
        )
    }

    private val SETTLEMENT_VALUES = setOf("city", "town", "village", "municipality", "hamlet")
}

@Serializable
internal data class PhotonResponse(
    val features: List<PhotonFeature> = emptyList(),
)

@Serializable
internal data class PhotonFeature(
    val geometry: PhotonGeometry? = null,
    val properties: PhotonProperties = PhotonProperties(),
)

@Serializable
internal data class PhotonGeometry(
    val coordinates: List<Double> = emptyList(),
)

@Serializable
internal data class PhotonProperties(
    @SerialName("osm_id") val osmId: Long? = null,
    @SerialName("osm_type") val osmType: String? = null,
    @SerialName("osm_key") val osmKey: String? = null,
    @SerialName("osm_value") val osmValue: String? = null,
    val type: String? = null,
    val name: String? = null,
    val street: String? = null,
    val housenumber: String? = null,
    val city: String? = null,
    val locality: String? = null,
    val district: String? = null,
    val county: String? = null,
    val state: String? = null,
    val country: String? = null,
)
