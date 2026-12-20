package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.i18n.L10n
import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.net.ViceHttp
import com.vicemaps.vicenav.net.getText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.util.Locale

/**
 * Backup geocoder on the public Nominatim API (OpenStreetMap), used when Photon is unreachable.
 *
 * The usage policy allows at most one request per second per app, so every call goes through a
 * process-wide throttle; a superseded (cancelled) search waiting for its slot never hits the
 * server. Results are requested in Italian.
 */
class NominatimClient(
    private val client: OkHttpClient = ViceHttp.client,
    private val searchEndpoint: HttpUrl = "https://nominatim.openstreetmap.org/search".toHttpUrl(),
    private val reverseEndpoint: HttpUrl = "https://nominatim.openstreetmap.org/reverse".toHttpUrl(),
) {
    /**
     * Free-text search. With [near], two lookups are combined: towns and cities matching the text
     * anywhere (so "Trento" finds the city, not a local bus stop named Trento), then the places
     * inside a [SEARCH_RADIUS_METERS] box sorted by distance (so "via Roma" is the nearby one).
     */
    suspend fun search(query: String, near: GeoPoint?, limit: Int): List<PlaceSuggestion> {
        if (near == null) return fetch(buildSearchUrl(query, null, null, bounded = false, limit = limit), null)
        val local = fetchParsed(buildSearchUrl(query, near, SEARCH_RADIUS_METERS, bounded = true, limit = limit), near)
        val wide = try {
            fetchParsed(buildSearchUrl(query, near, SEARCH_RADIUS_METERS, bounded = false, limit = limit), near)
        } catch (cancelled: kotlin.coroutines.cancellation.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        return mergeTextResults(local, wide, limit)
    }

    /**
     * Places of one category ([osmTag] like `amenity:restaurant`) around [near], nearest first.
     *
     * Nominatim ranks results by importance, not distance, so a single wide box can drop a
     * restaurant right next to the user when the area is dense. The search therefore sweeps
     * growing boxes from [radii] (starting at 250 m) and merges every batch: tight boxes return
     * the closest places, wider boxes add the rest. [onPartial] receives the merged list after
     * each batch, and the sweep stops once [minResults] places are collected or the boxes end.
     */
    suspend fun searchCategory(
        query: String,
        osmTag: String?,
        near: GeoPoint,
        limit: Int,
        maxRadiusMeters: Double,
        useTagQuery: Boolean = true,
        radii: List<Double> = CATEGORY_RADII_METERS,
        minResults: Int = limit,
        onPartial: (suspend (List<PlaceSuggestion>) -> Unit)? = null,
    ): List<PlaceSuggestion> {
        val phrase = if (useTagQuery) tagQueryFor(osmTag) ?: categoryPhrase(query) else categoryPhrase(query)
        val stopAt = minResults.coerceIn(1, limit)
        val batches = mutableListOf<List<PlaceSuggestion>>()
        for (radius in radii.filter { it < maxRadiusMeters }.distinct() + maxRadiusMeters) {
            val raw = fetchParsed(
                buildSearchUrl(phrase, near, radius, bounded = true, limit = CATEGORY_FETCH_LIMIT),
                near,
            )
            batches.add(filterByTag(raw, osmTag).map { it.suggestion })
            val merged = mergeCategoryResults(batches, limit)
            if (merged.isNotEmpty()) onPartial?.invoke(merged)
            if (merged.size >= stopAt) break
        }
        return mergeCategoryResults(batches, limit)
    }

    suspend fun reverse(location: GeoPoint): PlaceSuggestion? {
        val body = throttled { client.getText(buildReverseUrl(location)) }
        return withContext(Dispatchers.Default) { NominatimParser.parseReverse(body, location) }
    }

    private suspend fun fetch(url: HttpUrl, near: GeoPoint?): List<PlaceSuggestion> =
        fetchParsed(url, near).map { it.suggestion }

    private suspend fun fetchParsed(url: HttpUrl, near: GeoPoint?): List<NominatimParser.Parsed> {
        val body = throttled { client.getText(url) }
        return withContext(Dispatchers.Default) { NominatimParser.parse(body, near) }
    }

    internal fun buildSearchUrl(
        query: String,
        near: GeoPoint?,
        radiusMeters: Double?,
        bounded: Boolean,
        limit: Int,
    ): HttpUrl = searchEndpoint.newBuilder()
        .addQueryParameter("q", query)
        .addQueryParameter("format", "jsonv2")
        .addQueryParameter("addressdetails", "1")
        .addQueryParameter("accept-language", "it")
        .addQueryParameter("limit", limit.coerceIn(1, MAX_LIMIT).toString())
        .apply {
            if (near != null && radiusMeters != null) {
                addQueryParameter("viewbox", viewbox(near, radiusMeters))
                if (bounded) addQueryParameter("bounded", "1")
            }
        }
        .build()

    internal fun buildReverseUrl(location: GeoPoint): HttpUrl = reverseEndpoint.newBuilder()
        .addQueryParameter("lat", String.format(Locale.US, "%.6f", location.lat))
        .addQueryParameter("lon", String.format(Locale.US, "%.6f", location.lon))
        .addQueryParameter("format", "jsonv2")
        .addQueryParameter("addressdetails", "1")
        .addQueryParameter("accept-language", "it")
        .addQueryParameter("zoom", "18")
        .build()

    /** Nominatim `viewbox` (left,top,right,bottom) covering [radiusMeters] around [center]. */
    private fun viewbox(center: GeoPoint, radiusMeters: Double): String {
        val latDelta = radiusMeters / METERS_PER_DEGREE_LAT
        val lonDelta = latDelta / kotlin.math.cos(Math.toRadians(center.lat)).coerceAtLeast(0.01)
        return String.format(
            Locale.US,
            "%.5f,%.5f,%.5f,%.5f",
            center.lon - lonDelta,
            center.lat + latDelta,
            center.lon + lonDelta,
            center.lat - latDelta,
        )
    }

    companion object {
        const val SEARCH_RADIUS_METERS = 50_000.0
        private const val MAX_LIMIT = 40
        private const val CATEGORY_FETCH_LIMIT = 40

        /** Boxes swept for a single category: tight first so the closest places are never lost. */
        internal val CATEGORY_RADII_METERS = listOf(250.0, 500.0, 1_000.0, 2_000.0, 4_000.0, 8_000.0, 16_000.0)
        private const val METERS_PER_DEGREE_LAT = 111_320.0
        private const val MIN_INTERVAL_MILLIS = 1_100L

        /** Settlements and larger areas (city, town, county...) in Nominatim `place_rank` terms. */
        private const val MAX_SETTLEMENT_PLACE_RANK = 16

        /** Towns from the wide lookup first, then local places nearest first, then the rest. */
        internal fun mergeTextResults(
            local: List<NominatimParser.Parsed>,
            wide: List<NominatimParser.Parsed>,
            limit: Int,
        ): List<PlaceSuggestion> {
            val settlements = wide.filter { (it.placeRank ?: Int.MAX_VALUE) <= MAX_SETTLEMENT_PLACE_RANK }
            val nearby = local.sortedBy { it.suggestion.distanceMeters ?: Double.MAX_VALUE }
            return (settlements + nearby + wide)
                .map { it.suggestion }
                .distinctBy { it.id }
                .take(limit)
        }

        /** Converts a Photon-style `key:value` tag into a Nominatim `[key=value]` query. */
        internal fun tagQueryFor(osmTag: String?): String? {
            if (osmTag.isNullOrBlank()) return null
            val parts = osmTag.split(':', limit = 2)
            if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) return null
            return "[${parts[0].trim()}=${parts[1].trim()}]"
        }

        /**
         * Combines results from progressive radii without dropping closer places from smaller
         * boxes, deduplicating by OSM id and normalized `(title, subtitle)`, sorted nearest first.
         */
        internal fun mergeCategoryResults(
            batches: List<List<PlaceSuggestion>>,
            limit: Int,
        ): List<PlaceSuggestion> {
            val byId = LinkedHashMap<String, PlaceSuggestion>()
            val seenLabels = HashSet<Pair<String, String>>()
            for (batch in batches) {
                for (item in batch) {
                    val labelKey = item.title.trim().lowercase(Locale.ITALIAN) to
                        item.subtitle.trim().lowercase(Locale.ITALIAN)
                    if (item.id in byId || labelKey in seenLabels) continue
                    byId[item.id] = item
                    seenLabels.add(labelKey)
                }
            }
            return byId.values
                .sortedBy { it.distanceMeters ?: Double.MAX_VALUE }
                .take(limit)
        }

        private val throttleMutex = Mutex()
        private var lastRequestAt = 0L

        /** Runs [block] at most once per [MIN_INTERVAL_MILLIS] across the whole process. */
        internal suspend fun <T> throttled(block: suspend () -> T): T = throttleMutex.withLock {
            val wait = lastRequestAt + MIN_INTERVAL_MILLIS - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            lastRequestAt = System.currentTimeMillis()
            block()
        }

        /** Nominatim special phrases differ from the Photon queries for a few categories. */
        internal fun categoryPhrase(query: String): String = when (query) {
            "bank" -> "banks"
            "train station" -> "railway station"
            else -> query
        }

        /** Keeps only places tagged [osmTag] when specified (never falling back to random streets). */
        internal fun filterByTag(
            results: List<NominatimParser.Parsed>,
            osmTag: String?,
        ): List<NominatimParser.Parsed> {
            if (osmTag == null) return results
            val accepted = TAG_ALIASES[osmTag] ?: setOf(osmTag)
            return results.filter { it.osmTag in accepted }
        }

        private val TAG_ALIASES = mapOf(
            "amenity:bar" to setOf("amenity:bar", "amenity:pub"),
            "amenity:restaurant" to setOf("amenity:restaurant", "amenity:fast_food"),
        )
    }
}

/** Parses Nominatim `jsonv2` answers into [PlaceSuggestion]s with Photon-style ids (`N123`). */
object NominatimParser {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    data class Parsed(
        val suggestion: PlaceSuggestion,
        val osmTag: String,
        val hasExplicitName: Boolean = true,
        val placeRank: Int? = null,
    )

    fun parse(body: String, near: GeoPoint? = null): List<Parsed> =
        json.decodeFromString<List<NominatimPlace>>(body)
            .mapNotNull { it.toParsed(near) }
            .distinctBy { it.suggestion.title to it.suggestion.subtitle }

    fun parseReverse(body: String, near: GeoPoint? = null): PlaceSuggestion? {
        if (body.contains("\"error\"")) return null
        return json.decodeFromString<NominatimPlace>(body).toParsed(near)?.suggestion
    }

    private fun NominatimPlace.toParsed(near: GeoPoint?): Parsed? {
        val location = GeoPoint(lat = lat?.toDoubleOrNull() ?: return null, lon = lon?.toDoubleOrNull() ?: return null)
        val a = address
        val streetLine = listOfNotNull(a.road ?: a.pedestrian ?: a.square, a.houseNumber)
            .joinToString(" ").ifBlank { null }
        val place = a.city ?: a.town ?: a.village ?: a.hamlet ?: a.suburb ?: a.county
        val osmTagKey = "${category.orEmpty()}:${type.orEmpty()}"
        val fallbackTitle = if (name.isNullOrBlank()) UNNAMED_TAG_LABELS[osmTagKey]?.let(L10n::t) else null
        val title = name?.takeIf { it.isNotBlank() }
            ?: fallbackTitle
            ?: streetLine
            ?: place
            ?: displayName?.substringBefore(',')?.takeIf { it.isNotBlank() }
            ?: return null
        val subtitle = listOfNotNull(
            streetLine?.takeIf { !name.isNullOrBlank() || fallbackTitle != null },
            place,
            a.state ?: a.country,
        )
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(title, ignoreCase = true) }
            .distinct()
            .joinToString(", ")
        val prefix = when (osmType) {
            "node" -> "N"
            "way" -> "W"
            "relation" -> "R"
            else -> "X"
        }
        return Parsed(
            suggestion = PlaceSuggestion(
                id = "$prefix${osmId ?: "${location.lat},${location.lon}"}",
                title = title,
                subtitle = subtitle,
                location = location,
                distanceMeters = near?.distanceTo(location),
            ),
            osmTag = osmTagKey,
            hasExplicitName = !name.isNullOrBlank(),
            placeRank = placeRank,
        )
    }

    /** Italian fallback titles for POIs mapped without a name (same labels as the map icons). */
    private val UNNAMED_TAG_LABELS = mapOf(
        "amenity:restaurant" to "Ristorante",
        "amenity:fast_food" to "Fast food",
        "amenity:cafe" to "Caffetteria",
        "amenity:bar" to "Bar",
        "amenity:pub" to "Pub",
        "amenity:ice_cream" to "Gelateria",
        "shop:bakery" to "Panetteria",
        "tourism:hotel" to "Hotel",
        "amenity:fuel" to "Distributore",
        "amenity:charging_station" to "Colonnina di ricarica",
        "amenity:car_wash" to "Autolavaggio",
        "amenity:parking" to "Parcheggio",
        "shop:car_repair" to "Officina",
        "amenity:pharmacy" to "Farmacia",
        "amenity:hospital" to "Ospedale",
        "shop:supermarket" to "Supermercato",
        "shop:tobacco" to "Tabaccheria",
        "shop:hairdresser" to "Parrucchiere",
        "amenity:bank" to "Banca",
        "amenity:atm" to "Bancomat",
        "amenity:police" to "Polizia",
        "leisure:fitness_centre" to "Palestra",
        "amenity:cinema" to "Cinema",
        "amenity:theatre" to "Teatro",
        "railway:station" to "Stazione",
        "amenity:post_office" to "Ufficio postale",
    )
}

@Serializable
internal data class NominatimPlace(
    val lat: String? = null,
    val lon: String? = null,
    @SerialName("osm_type") val osmType: String? = null,
    @SerialName("osm_id") val osmId: Long? = null,
    val category: String? = null,
    val type: String? = null,
    val name: String? = null,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("place_rank") val placeRank: Int? = null,
    val address: NominatimAddress = NominatimAddress(),
)

@Serializable
internal data class NominatimAddress(
    val road: String? = null,
    val pedestrian: String? = null,
    val square: String? = null,
    @SerialName("house_number") val houseNumber: String? = null,
    val suburb: String? = null,
    val hamlet: String? = null,
    val village: String? = null,
    val town: String? = null,
    val city: String? = null,
    val county: String? = null,
    val state: String? = null,
    val country: String? = null,
)
