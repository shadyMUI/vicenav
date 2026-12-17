package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.net.ViceHttp
import com.vicemaps.vicenav.net.getText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.util.Locale

/** Quick-access POI categories shown beneath the search bar in Explore mode. */
enum class QuickSearchCategory(
    val label: String,
    val primaryQuery: String,
    val fallbackQuery: String,
) {
    FUEL("Benzinaio", "fuel", "benzinaio"),
    PARKING("Parcheggio", "parking", "parcheggio"),
    FOOD("Cibo", "restaurant", "ristorante"),
    CAFE("Bar", "cafe", "bar"),
    REPAIR("Officina", "car repair", "officina"),
}

/**
 * Place autocomplete and reverse geocoding backed by the public Photon API (OpenStreetMap data).
 *
 * The `lang` parameter is intentionally omitted: the public instance answers HTTP 400 for
 * unsupported languages such as `it`, and without it Photon returns the local OSM names.
 */
class GeocodingRepository(
    private val client: OkHttpClient = ViceHttp.client,
    private val endpoint: HttpUrl = "https://photon.komoot.io/api/".toHttpUrl(),
    private val reverseEndpoint: HttpUrl = "https://photon.komoot.io/reverse".toHttpUrl(),
) {
    suspend fun search(query: String, near: GeoPoint?, limit: Int = DEFAULT_LIMIT): List<PlaceSuggestion> {
        val trimmed = query.trim()
        if (trimmed.length < MIN_QUERY_LENGTH) return emptyList()
        val body = client.getText(buildUrl(trimmed, near, limit))
        return withContext(Dispatchers.Default) { PhotonParser.parse(body, near) }
    }

    /**
     * Searches a nearby POI category and sorts the results by straight-line distance from [near].
     * Tries the fallback Italian/English query if the primary query yields no results.
     */
    suspend fun searchCategory(
        category: QuickSearchCategory,
        near: GeoPoint?,
        limit: Int = DEFAULT_LIMIT,
    ): List<PlaceSuggestion> {
        val primary = search(category.primaryQuery, near = near, limit = limit)
        val raw = if (primary.isNotEmpty()) {
            primary
        } else {
            search(category.fallbackQuery, near = near, limit = limit)
        }
        return raw.sortedBy { it.distanceMeters ?: Double.MAX_VALUE }
    }

    /** Reverse geocodes a map coordinate (used for long-press destination selection). */
    suspend fun reverse(location: GeoPoint): PlaceSuggestion? {
        val body = client.getText(buildReverseUrl(location))
        return withContext(Dispatchers.Default) {
            PhotonParser.parse(body, near = location).firstOrNull()
        }
    }

    internal fun buildUrl(query: String, near: GeoPoint?, limit: Int): HttpUrl =
        endpoint.newBuilder()
            .addQueryParameter("q", query)
            .apply {
                if (near != null) {
                    addQueryParameter("lat", String.format(Locale.US, "%.5f", near.lat))
                    addQueryParameter("lon", String.format(Locale.US, "%.5f", near.lon))
                }
            }
            .addQueryParameter("limit", limit.toString())
            .build()

    internal fun buildReverseUrl(location: GeoPoint): HttpUrl =
        reverseEndpoint.newBuilder()
            .addQueryParameter("lat", String.format(Locale.US, "%.6f", location.lat))
            .addQueryParameter("lon", String.format(Locale.US, "%.6f", location.lon))
            .build()

    companion object {
        const val MIN_QUERY_LENGTH = 3
        const val DEFAULT_LIMIT = 6
    }
}
