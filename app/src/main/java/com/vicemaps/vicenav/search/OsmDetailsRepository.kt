package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.net.ViceHttp
import com.vicemaps.vicenav.net.getText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.util.Locale

/**
 * Fetches contact and opening-hours tags for a tapped POI from OpenStreetMap.
 *
 * The vector tiles used by the map do not carry contact tags, so the POI coordinate is first
 * reverse-geocoded with Photon to find the OSM element, then its tags are read from the public
 * OSM API (`/api/0.6/{type}/{id}.json`). Any failure or missing tag simply returns `null`.
 */
class OsmDetailsRepository(
    private val client: OkHttpClient = ViceHttp.client,
    private val photonSearchEndpoint: HttpUrl = "https://photon.komoot.io/api/".toHttpUrl(),
    private val photonEndpoint: HttpUrl = "https://photon.komoot.io/reverse".toHttpUrl(),
    private val osmApiEndpoint: HttpUrl = "https://api.openstreetmap.org/api/0.6/".toHttpUrl(),
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    suspend fun detailsFor(location: GeoPoint, name: String? = null): PoiDetails? {
        val match = findOsmMatch(location, name) ?: return null
        val (type, id) = parseOsmRef(match.id) ?: return null
        val osmBody = client.getText(buildElementUrl(type, id))
        return withContext(Dispatchers.Default) {
            val tags = json.decodeFromString<OsmElementResponse>(osmBody)
                .elements.firstOrNull()?.tags
                ?: return@withContext null
            PoiDetails(
                phone = tags.value("phone", "contact:phone"),
                website = normalizeWebsite(tags.value("website", "contact:website", "url")),
                openingHours = tags.value("opening_hours"),
                address = buildAddress(tags),
            ).takeUnless { it.isEmpty }
        }
    }

    /**
     * Reverse geocoding often lands on the nearest street; searching the POI name around its
     * coordinates finds the actual venue first. Falls back to plain reverse geocoding.
     */
    private suspend fun findOsmMatch(location: GeoPoint, name: String?): PlaceSuggestion? {
        if (!name.isNullOrBlank()) {
            val searchBody = client.getText(buildSearchUrl(name, location))
            val found = withContext(Dispatchers.Default) {
                PhotonParser.parse(searchBody, near = location)
            }
            found.filter { it.location.distanceTo(location) <= MAX_MATCH_DISTANCE_METERS }
                .minByOrNull { it.location.distanceTo(location) }
                ?.let { return it }
        }
        val reverseBody = client.getText(buildReverseUrl(location))
        val nearest = withContext(Dispatchers.Default) {
            PhotonParser.parse(reverseBody, near = location).firstOrNull()
        }
        return nearest?.takeIf { it.location.distanceTo(location) <= MAX_MATCH_DISTANCE_METERS }
    }

    internal fun buildSearchUrl(name: String, location: GeoPoint): HttpUrl =
        photonSearchEndpoint.newBuilder()
            .addQueryParameter("q", name)
            .addQueryParameter("lat", String.format(Locale.US, "%.5f", location.lat))
            .addQueryParameter("lon", String.format(Locale.US, "%.5f", location.lon))
            .addQueryParameter("limit", "5")
            .build()

    private fun Map<String, String>.value(vararg keys: String): String? =
        keys.firstNotNullOfOrNull { key -> this[key]?.trim()?.takeIf { it.isNotEmpty() } }

    private fun buildAddress(tags: Map<String, String>): String? {
        val street = listOfNotNull(
            tags.value("addr:street"),
            tags.value("addr:housenumber"),
        ).joinToString(" ").trim().takeIf { it.isNotEmpty() }
            ?: tags.value("addr:full", "addr:place")
        val city = listOfNotNull(
            tags.value("addr:postcode"),
            tags.value("addr:city"),
        ).joinToString(" ").trim().takeIf { it.isNotEmpty() }
        return listOfNotNull(street, city).joinToString(", ").takeIf { it.isNotEmpty() }
    }

    private fun normalizeWebsite(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true)
        ) {
            value
        } else {
            "https://$value"
        }
    }

    private fun parseOsmRef(placeId: String): Pair<String, Long>? {
        val type = when (placeId.firstOrNull()) {
            'N' -> "node"
            'W' -> "way"
            'R' -> "relation"
            else -> return null
        }
        val id = placeId.drop(1).toLongOrNull() ?: return null
        return type to id
    }

    internal fun buildReverseUrl(location: GeoPoint): HttpUrl =
        photonEndpoint.newBuilder()
            .addQueryParameter("lat", String.format(Locale.US, "%.6f", location.lat))
            .addQueryParameter("lon", String.format(Locale.US, "%.6f", location.lon))
            .build()

    internal fun buildElementUrl(type: String, id: Long): HttpUrl =
        osmApiEndpoint.newBuilder()
            .addPathSegment(type)
            .addPathSegment("$id.json")
            .build()

    private companion object {
        const val MAX_MATCH_DISTANCE_METERS = 75.0
    }
}

@Serializable
internal data class OsmElementResponse(
    val elements: List<OsmElement> = emptyList(),
)

@Serializable
internal data class OsmElement(
    val tags: Map<String, String> = emptyMap(),
)
