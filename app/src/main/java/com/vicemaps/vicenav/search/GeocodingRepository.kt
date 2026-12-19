package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.net.ViceHttp
import com.vicemaps.vicenav.net.getText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.cos

/** Quick-access POI categories shown beneath the search bar in Explore mode. */
enum class QuickSearchCategory(
    val label: String,
    val primaryQuery: String,
    val primaryOsmTag: String,
    val fallbackQuery: String,
    val fallbackOsmTag: String,
    val iconId: String,
) {
    FUEL("Benzinaio", "fuel", "amenity:fuel", "benzinaio", "amenity:fuel", "poi_fuel"),
    PARKING("Parcheggio", "parking", "amenity:parking", "parcheggio", "amenity:parking", "poi_parking"),
    FOOD("Cibo", "restaurant", "amenity:restaurant", "fast food", "amenity:fast_food", "poi_restaurant"),
    CAFE("Bar", "bar", "amenity:bar", "cafe", "amenity:cafe", "poi_bar"),
    REPAIR("Officina", "car repair", "shop:car_repair", "officina", "shop:car_repair", "poi_repair"),
}

/**
 * A generic search term ("ristorante", "farmacia"...) mapped to an OSM category query that is
 * searched near the user, and to the icon shown on the place card.
 */
data class NearbyPlaceCategory(
    val label: String,
    val searchQuery: String,
    val osmTag: String,
    val iconId: String,
    val useTagQuery: Boolean = true,
)

/**
 * Italian and English generic place terms resolved to nearby POI categories.
 *
 * A keyword can map to several categories at once (like Google Maps: "cibo" shows restaurants,
 * supermarkets, fast food, bakeries and ice cream shops). Matching ignores accents, articles and
 * proximity phrases, and tolerates small typos (e.g. "ristornte", "benzinao").
 */
object NearbyCategories {
    private val combiningMarks = Regex("\\p{M}+")
    private val whitespace = Regex("\\s+")
    private val nonAlnum = Regex("[^a-z0-9&]+")
    private val proximityPhrases = listOf(
        "vicino a me", "qui vicino", "nei dintorni", "nelle vicinanze", "in zona", "dintorni",
        "vicino", "vicini", "vicina", "vicine", "intorno",
        "near me", "nearby", "around me", "around",
    )
    private val fillerWords = setOf(
        "un", "uno", "una", "il", "lo", "la", "l", "i", "gli", "le",
        "dei", "degli", "delle", "del", "della", "dello", "di", "da", "in", "a",
        "al", "allo", "alla", "ai", "agli", "alle", "per", "con", "su",
        "dove", "miglior", "migliore", "migliori", "buon", "buono", "buoni", "buone",
        "qualche", "aperto", "aperti", "aperta", "aperte", "ora", "adesso",
        "cercare", "cerco", "trovare", "trovami", "mostrami",
        "the", "best", "open", "now", "find", "search",
    )

    private val restaurant = NearbyPlaceCategory("Ristorante", "restaurant", "amenity:restaurant", "poi_restaurant")
    private val pizzeria = NearbyPlaceCategory("Pizzeria", "pizzeria", "amenity:restaurant", "poi_restaurant", useTagQuery = false)
    private val fastFood = NearbyPlaceCategory("Fast food", "fast food", "amenity:fast_food", "poi_fastfood")
    private val bar = NearbyPlaceCategory("Bar", "bar", "amenity:bar", "poi_bar")
    private val pub = NearbyPlaceCategory("Pub", "pub", "amenity:pub", "poi_bar")
    private val cafe = NearbyPlaceCategory("Caffetteria", "cafe", "amenity:cafe", "poi_cafe")
    private val iceCream = NearbyPlaceCategory("Gelateria", "ice cream", "amenity:ice_cream", "poi_cafe")
    private val bakery = NearbyPlaceCategory("Panetteria", "bakery", "shop:bakery", "poi_bakery")
    private val hotel = NearbyPlaceCategory("Hotel", "hotel", "tourism:hotel", "poi_place")
    private val fuel = NearbyPlaceCategory("Benzinaio", "fuel", "amenity:fuel", "poi_fuel")
    private val evCharging = NearbyPlaceCategory("Ricarica EV", "charging station", "amenity:charging_station", "poi_ev")
    private val carWash = NearbyPlaceCategory("Autolavaggio", "car wash", "amenity:car_wash", "poi_wash")
    private val parking = NearbyPlaceCategory("Parcheggio", "parking", "amenity:parking", "poi_parking")
    private val repair = NearbyPlaceCategory("Officina", "car repair", "shop:car_repair", "poi_repair")
    private val pharmacy = NearbyPlaceCategory("Farmacia", "pharmacy", "amenity:pharmacy", "poi_hospital")
    private val hospital = NearbyPlaceCategory("Ospedale", "hospital", "amenity:hospital", "poi_hospital")
    private val supermarket = NearbyPlaceCategory("Supermercato", "supermarket", "shop:supermarket", "poi_shop")
    private val tobacco = NearbyPlaceCategory("Tabaccheria", "tobacco", "shop:tobacco", "poi_shop")
    private val hairdresser = NearbyPlaceCategory("Parrucchiere", "hairdresser", "shop:hairdresser", "poi_barber")
    private val bank = NearbyPlaceCategory("Banca", "bank", "amenity:bank", "poi_bank")
    private val atm = NearbyPlaceCategory("Bancomat", "atm", "amenity:atm", "poi_bank")
    private val police = NearbyPlaceCategory("Polizia", "police", "amenity:police", "poi_police")
    private val gym = NearbyPlaceCategory("Palestra", "gym", "leisure:fitness_centre", "poi_gym")
    private val cinema = NearbyPlaceCategory("Cinema", "cinema", "amenity:cinema", "poi_cinema")
    private val theatre = NearbyPlaceCategory("Teatro", "theatre", "amenity:theatre", "poi_theatre")
    private val train = NearbyPlaceCategory("Stazione", "train station", "railway:station", "poi_train")
    private val post = NearbyPlaceCategory("Ufficio postale", "post office", "amenity:post_office", "poi_place")

    private val aliases: Map<String, List<NearbyPlaceCategory>> = buildMap {
        fun add(categories: List<NearbyPlaceCategory>, vararg terms: String) {
            for (term in terms) put(normalize(term), categories)
        }

        fun add(category: NearbyPlaceCategory, vararg terms: String) = add(listOf(category), *terms)

        add(restaurant, "ristorante", "ristoranti", "restaurant", "restaurants", "trattoria", "trattorie", "osteria", "osterie")
        add(pizzeria, "pizzeria", "pizzerie", "pizza", "pizze")
        add(fastFood, "fast food", "fastfood")
        add(listOf(bar, cafe, pub), "bar", "bars")
        add(pub, "pub", "birreria", "birrerie")
        add(cafe, "caffe", "caffetteria", "cafe", "coffee")
        add(iceCream, "gelateria", "gelaterie", "gelato", "gelati", "ice cream")
        add(bakery, "panetteria", "panetterie", "panificio", "forno", "pasticceria", "pasticcerie", "bakery")
        add(hotel, "hotel", "albergo", "alberghi", "b&b", "bed and breakfast")
        add(
            fuel,
            "benzinaio", "benzinai", "benzina", "carburante", "distributore", "distributori",
            "fuel", "gas station", "stazione di servizio",
        )
        add(evCharging, "ricarica", "ricarica ev", "colonnina", "colonnine", "colonnina elettrica", "charging station")
        add(carWash, "autolavaggio", "lavaggio auto", "car wash")
        add(parking, "parcheggio", "parcheggi", "parking")
        add(repair, "officina", "officine", "autofficina", "meccanico", "meccanici", "car repair")
        add(pharmacy, "farmacia", "farmacie", "pharmacy")
        add(hospital, "ospedale", "ospedali", "hospital", "pronto soccorso")
        add(supermarket, "supermercato", "supermercati", "supermarket", "alimentari", "minimarket", "market")
        add(tobacco, "tabaccheria", "tabaccherie", "tabaccaio", "tabacchi", "tobacco")
        add(hairdresser, "parrucchiere", "parrucchieri", "barbiere", "hairdresser")
        add(bank, "banca", "banche", "bank")
        add(atm, "bancomat", "atm")
        add(police, "polizia", "carabinieri", "police")
        add(gym, "palestra", "palestre", "gym")
        add(cinema, "cinema")
        add(theatre, "teatro", "teatri", "theatre", "theater")
        add(train, "stazione", "stazioni", "stazione ferroviaria", "treno", "treni", "train station")
        add(post, "posta", "poste", "ufficio postale", "post office")

        // Keyword groups: one search shows several kinds of nearby places, like Google Maps.
        add(
            listOf(restaurant, supermarket, fastFood, bakery, iceCream),
            "cibo", "cibi", "food", "mangiare", "dove mangiare", "mangiare fuori", "pranzo", "cena",
            "ristorazione", "cibo e bevande",
        )
        add(listOf(restaurant, fastFood), "take away", "takeaway", "asporto", "cibo veloce")
        add(listOf(cinema, theatre, gym, bar, pub), "svago", "divertimento", "tempo libero", "vita notturna", "cosa fare")
        add(listOf(pharmacy, hospital), "salute", "sanita", "medico", "medici", "cure")
        add(
            listOf(supermarket, bakery, tobacco, hairdresser),
            "shopping", "negozi", "negozio", "spesa", "acquisti", "fare la spesa",
        )
        add(listOf(fuel, evCharging, parking, repair, carWash), "auto", "macchina", "automobile", "veicolo", "servizi auto")
        add(listOf(train, fuel, parking, evCharging), "trasporti", "trasporto", "muoversi", "viaggio", "viaggi")
        add(listOf(bank, atm, post, pharmacy, police), "servizi", "servizi utili")
        add(listOf(cafe, bakery, iceCream), "colazione", "dolci", "dolce", "pausa caffe")
        add(listOf(hotel, restaurant, bar), "turismo", "vacanza", "weekend")
    }

    /** Returns every nearby category matching [query] (groups can include several), or empty. */
    fun forQueryAll(query: String): List<NearbyPlaceCategory> {
        val norm = normalize(query)
        if (norm.isEmpty()) return emptyList()
        aliases[norm]?.let { return it }
        val stripped = stripFillers(stripProximity(norm))
        if (stripped.isNotEmpty()) {
            aliases[stripped]?.let { return it }
            fuzzyMatch(stripped)?.let { return it }
        }
        return emptyList()
    }

    /** Primary nearby category for a generic query, or `null` for a specific search term. */
    fun forQuery(query: String): NearbyPlaceCategory? = forQueryAll(query).firstOrNull()

    private fun stripProximity(normalized: String): String {
        var current = normalized
        var changed = true
        while (changed) {
            changed = false
            for (phrase in proximityPhrases) {
                if (current.endsWith(" $phrase")) {
                    current = current.removeSuffix(" $phrase").trim()
                    changed = true
                } else if (current.startsWith("$phrase ")) {
                    current = current.removePrefix("$phrase ").trim()
                    changed = true
                }
            }
        }
        return current
    }

    private fun stripFillers(normalized: String): String =
        normalized.split(' ').filter { it.isNotEmpty() && it !in fillerWords }.joinToString(" ")

    /**
     * Tolerates small typos: aliases up to 4 characters must match exactly, 5-7 characters allow
     * one edit, 8-13 allow two edits and longer ones three. Longest matching alias wins on ties.
     */
    private fun fuzzyMatch(text: String): List<NearbyPlaceCategory>? {
        var bestDistance = Int.MAX_VALUE
        var bestKeyLength = 0
        var best: List<NearbyPlaceCategory>? = null
        for ((key, categories) in aliases) {
            val allowed = allowedTypos(key.length)
            if (allowed == 0 || abs(key.length - text.length) > allowed) continue
            val distance = editDistance(text, key)
            if (distance > allowed) continue
            if (distance < bestDistance || (distance == bestDistance && key.length > bestKeyLength)) {
                bestDistance = distance
                bestKeyLength = key.length
                best = categories
            }
        }
        return best
    }

    private fun allowedTypos(length: Int): Int = when {
        length <= 4 -> 0
        length <= 7 -> 1
        length <= 13 -> 2
        else -> 3
    }

    /** Optimal string alignment distance (Damerau-Levenshtein with adjacent transpositions). */
    internal fun editDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var value = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    value = minOf(value, d[i - 2][j - 2] + 1)
                }
                d[i][j] = value
            }
        }
        return d[a.length][b.length]
    }

    internal fun normalize(query: String): String =
        Normalizer.normalize(query.trim().lowercase(Locale.ITALIAN), Normalizer.Form.NFD)
            .replace(combiningMarks, "")
            .replace(nonAlnum, " ")
            .replace(whitespace, " ")
            .trim()
}

/**
 * Place autocomplete and reverse geocoding backed by the public Photon API (OpenStreetMap data),
 * with Nominatim as backup.
 *
 * Photon is a single free server that is sometimes down or throttles clients, so its calls use a
 * short timeout; after a failure every search goes to [nominatim] for [PHOTON_RETRY_AFTER_MILLIS]
 * before Photon is tried again. The breaker is shared by all instances. When Photon is up but
 * finds nothing, the query is also tried on Nominatim before giving up.
 *
 * The `lang` parameter is intentionally omitted: the public instance answers HTTP 400 for
 * unsupported languages such as `it`, and without it Photon returns the local OSM names.
 */
class GeocodingRepository(
    client: OkHttpClient = ViceHttp.client,
    private val endpoint: HttpUrl = "https://photon.komoot.io/api/".toHttpUrl(),
    private val reverseEndpoint: HttpUrl = "https://photon.komoot.io/reverse".toHttpUrl(),
    private val nominatim: NominatimClient = NominatimClient(client),
) {
    private val photonClient: OkHttpClient = client.newBuilder()
        .connectTimeout(PHOTON_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(PHOTON_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    private data class CategoryCacheKey(
        val query: String,
        val tag: String,
        val useTagQuery: Boolean,
        val latCell: Long,
        val lonCell: Long,
    )

    private data class CategoryCacheEntry(val results: List<PlaceSuggestion>, val storedAt: Long)

    private val categoryCache = ConcurrentHashMap<CategoryCacheKey, CategoryCacheEntry>()

    suspend fun search(
        query: String,
        near: GeoPoint?,
        limit: Int = DEFAULT_LIMIT,
        osmTag: String? = null,
        maxDistanceMeters: Double? = null,
    ): List<PlaceSuggestion> {
        val trimmed = query.trim()
        if (trimmed.length < MIN_QUERY_LENGTH) return emptyList()
        var photonResult: List<PlaceSuggestion>? = null
        if (System.currentTimeMillis() >= photonRetryAt) {
            try {
                val body = photonClient.getText(buildUrl(trimmed, near, limit, osmTag, maxDistanceMeters))
                photonResult = withContext(Dispatchers.Default) { PhotonParser.parse(body, near) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                photonRetryAt = System.currentTimeMillis() + PHOTON_RETRY_AFTER_MILLIS
            }
        }
        if (!photonResult.isNullOrEmpty()) return photonResult
        return try {
            if (near != null && maxDistanceMeters != null) {
                nominatim.searchCategory(
                    trimmed,
                    osmTag,
                    near,
                    limit,
                    maxDistanceMeters,
                    useTagQuery = false,
                    minResults = minOf(limit, TEXT_CATEGORY_STOP_RESULTS),
                )
            } else {
                nominatim.search(trimmed, near, limit)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (photonResult != null) photonResult else throw error
        }
    }

    /**
     * Searches a quick-chip category near the user. Chip labels that map to a keyword group
     * (e.g. "Cibo") return several categories at once.
     */
    suspend fun searchCategory(
        category: QuickSearchCategory,
        near: GeoPoint?,
        limit: Int = NEARBY_LIMIT,
    ): List<PlaceSuggestion> {
        val grouped = NearbyCategories.forQueryAll(category.label)
        if (grouped.size > 1) return searchNearbyCategories(grouped, near, limit)
        val primary = searchNearby(
            query = category.primaryQuery,
            osmTag = category.primaryOsmTag,
            near = near,
            limit = limit,
            useTagQuery = true,
        )
        if (category.fallbackOsmTag == category.primaryOsmTag || primary.size >= CATEGORY_MERGE_THRESHOLD) {
            return primary
        }
        val fallback = searchNearby(
            query = category.fallbackQuery,
            osmTag = category.fallbackOsmTag,
            near = near,
            limit = limit,
            useTagQuery = true,
        )
        return NominatimClient.mergeCategoryResults(listOf(primary, fallback), limit)
    }

    /**
     * Searches several nearby categories (one keyword, e.g. "cibo") and merges the places by
     * distance. Results are published to [onPartial] after each category, so the UI can show
     * restaurants immediately and add supermarkets, bakeries... as they arrive. Fresh batches are
     * cached for [CATEGORY_CACHE_TTL_MILLIS] near the same spot.
     */
    suspend fun searchNearbyCategories(
        categories: List<NearbyPlaceCategory>,
        near: GeoPoint?,
        limit: Int = NEARBY_LIMIT,
        onPartial: suspend (List<PlaceSuggestion>) -> Unit = {},
    ): List<PlaceSuggestion> {
        if (near == null || categories.isEmpty()) return emptyList()
        val perCategoryLimit = (limit / categories.size + 2).coerceIn(4, 8)
        val batches = mutableListOf<List<PlaceSuggestion>>()
        var started = 0
        var failed = 0
        var lastError: Exception? = null
        for (category in categories) {
            val cached = categoryCacheGet(category, near)
            if (cached != null) {
                if (cached.isNotEmpty()) batches.add(cached)
                continue
            }
            started++
            val found = try {
                searchNearby(
                    query = category.searchQuery,
                    osmTag = category.osmTag,
                    near = near,
                    limit = perCategoryLimit,
                    useTagQuery = category.useTagQuery,
                    searchRadii = MULTI_CATEGORY_RADII_METERS,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failed++
                lastError = error
                continue
            }
            categoryCachePut(category, near, found)
            if (found.isNotEmpty()) batches.add(found)
            val partial = NominatimClient.mergeCategoryResults(batches, limit)
            if (partial.isNotEmpty()) onPartial(partial)
        }
        if (started > 0 && failed == started && batches.isEmpty() && lastError != null) throw lastError!!
        val merged = NominatimClient.mergeCategoryResults(batches, limit)
        if (merged.isNotEmpty()) onPartial(merged)
        return merged
    }

    /**
     * Category search near the user: only results within [NEARBY_RADIUS_METERS], nearest first.
     * Pure OSM tag categories ([useTagQuery] = true) hit Nominatim `[key=value]` first because
     * Photon only matches text inside venue names.
     */
    suspend fun searchNearby(
        query: String,
        osmTag: String?,
        near: GeoPoint?,
        limit: Int = NEARBY_LIMIT,
        useTagQuery: Boolean = true,
        searchRadii: List<Double>? = null,
        onPartial: (suspend (List<PlaceSuggestion>) -> Unit)? = null,
    ): List<PlaceSuggestion> {
        if (near != null && osmTag != null && useTagQuery) {
            val tagResults = try {
                nominatim.searchCategory(
                    query = query,
                    osmTag = osmTag,
                    near = near,
                    limit = limit,
                    maxRadiusMeters = NEARBY_RADIUS_METERS,
                    useTagQuery = true,
                    radii = searchRadii ?: NominatimClient.CATEGORY_RADII_METERS,
                    onPartial = onPartial,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            if (tagResults.isNotEmpty()) return sortNearby(tagResults, near)
        }
        val primary = search(
            query = query,
            near = near,
            limit = limit,
            osmTag = osmTag,
            maxDistanceMeters = NEARBY_RADIUS_METERS,
        )
        if (!useTagQuery && near != null && primary.size < MIN_CATEGORY_RESULTS) {
            val backup = try {
                nominatim.searchCategory(
                    query = query,
                    osmTag = osmTag,
                    near = near,
                    limit = limit,
                    maxRadiusMeters = NEARBY_RADIUS_METERS,
                    useTagQuery = false,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            return sortNearby(NominatimClient.mergeCategoryResults(listOf(primary, backup), limit), near)
        }
        return sortNearby(primary, near)
    }

    /** Reverse geocodes a map coordinate (used for long-press destination selection). */
    suspend fun reverse(location: GeoPoint): PlaceSuggestion? = withFallback(
        photon = {
            val body = photonClient.getText(buildReverseUrl(location))
            withContext(Dispatchers.Default) { PhotonParser.parse(body, near = location).firstOrNull() }
        },
        backup = { nominatim.reverse(location) },
    )

    /** True while Photon is skipped and searches go to Nominatim. */
    val isUsingBackup: Boolean
        get() = System.currentTimeMillis() < photonRetryAt

    /** Runs [photon] unless the breaker is open; on failure opens it and runs [backup]. */
    private suspend fun <T> withFallback(photon: suspend () -> T, backup: suspend () -> T): T {
        if (System.currentTimeMillis() >= photonRetryAt) {
            try {
                return photon()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                photonRetryAt = System.currentTimeMillis() + PHOTON_RETRY_AFTER_MILLIS
            }
        }
        return backup()
    }

    private fun categoryCacheKey(category: NearbyPlaceCategory, near: GeoPoint): CategoryCacheKey =
        CategoryCacheKey(
            query = category.searchQuery,
            tag = category.osmTag,
            useTagQuery = category.useTagQuery,
            latCell = Math.round(near.lat * CACHE_CELLS_PER_DEGREE),
            lonCell = Math.round(near.lon * CACHE_CELLS_PER_DEGREE),
        )

    private fun categoryCacheGet(category: NearbyPlaceCategory, near: GeoPoint): List<PlaceSuggestion>? {
        val key = categoryCacheKey(category, near)
        val entry = categoryCache[key] ?: return null
        if (System.currentTimeMillis() - entry.storedAt > CATEGORY_CACHE_TTL_MILLIS) {
            categoryCache.remove(key, entry)
            return null
        }
        return entry.results
    }

    private fun categoryCachePut(category: NearbyPlaceCategory, near: GeoPoint, results: List<PlaceSuggestion>) {
        if (results.isEmpty()) return
        if (categoryCache.size >= MAX_CATEGORY_CACHE_ENTRIES) categoryCache.clear()
        categoryCache[categoryCacheKey(category, near)] = CategoryCacheEntry(results, System.currentTimeMillis())
    }

    internal fun buildUrl(
        query: String,
        near: GeoPoint?,
        limit: Int,
        osmTag: String? = null,
        maxDistanceMeters: Double? = null,
    ): HttpUrl =
        endpoint.newBuilder()
            .addQueryParameter("q", query)
            .apply {
                osmTag?.let { addQueryParameter("osm_tag", it) }
                if (near != null) {
                    if (maxDistanceMeters != null) {
                        addQueryParameter("bbox", nearbyBoundingBox(near, maxDistanceMeters))
                    }
                    addQueryParameter("lat", String.format(Locale.US, "%.5f", near.lat))
                    addQueryParameter("lon", String.format(Locale.US, "%.5f", near.lon))
                }
            }
            .addQueryParameter("limit", limit.toString())
            .build()

    /** Photon `bbox` (minLon,minLat,maxLon,maxLat) covering [radiusMeters] around [center]. */
    internal fun nearbyBoundingBox(center: GeoPoint, radiusMeters: Double): String {
        val latDelta = radiusMeters / METERS_PER_DEGREE_LAT
        val lonDelta = latDelta / cos(Math.toRadians(center.lat)).coerceAtLeast(MIN_COS_LATITUDE)
        return String.format(
            Locale.US,
            "%.5f,%.5f,%.5f,%.5f",
            center.lon - lonDelta,
            center.lat - latDelta,
            center.lon + lonDelta,
            center.lat + latDelta,
        )
    }

    internal fun buildReverseUrl(location: GeoPoint): HttpUrl =
        reverseEndpoint.newBuilder()
            .addQueryParameter("lat", String.format(Locale.US, "%.6f", location.lat))
            .addQueryParameter("lon", String.format(Locale.US, "%.6f", location.lon))
            .build()

    companion object {
        const val MIN_QUERY_LENGTH = 3
        const val DEFAULT_LIMIT = 6
        const val NEARBY_LIMIT = 40
        const val NEARBY_RADIUS_METERS = 30_000.0
        private const val MIN_CATEGORY_RESULTS = 3
        private const val CATEGORY_MERGE_THRESHOLD = 8
        private const val TEXT_CATEGORY_STOP_RESULTS = 12
        private const val PHOTON_CONNECT_TIMEOUT_SECONDS = 2L
        private const val PHOTON_CALL_TIMEOUT_SECONDS = 4L
        private const val PHOTON_RETRY_AFTER_MILLIS = 2 * 60_000L
        private const val CATEGORY_CACHE_TTL_MILLIS = 2 * 60_000L
        private const val MAX_CATEGORY_CACHE_ENTRIES = 120
        private const val CACHE_CELLS_PER_DEGREE = 200.0

        /** Radii used per category when a keyword maps to several categories (dense first). */
        internal val MULTI_CATEGORY_RADII_METERS = listOf(700.0, 1_500.0, 3_000.0, 6_000.0, 12_000.0)

        @Volatile
        private var photonRetryAt = 0L
        private const val METERS_PER_DEGREE_LAT = 111_320.0
        private const val MIN_COS_LATITUDE = 0.01

        /** Keeps results within [maxDistanceMeters] of [near], nearest first. */
        internal fun sortNearby(
            results: List<PlaceSuggestion>,
            near: GeoPoint?,
            maxDistanceMeters: Double = NEARBY_RADIUS_METERS,
        ): List<PlaceSuggestion> {
            if (near == null) return results.sortedBy { it.distanceMeters ?: Double.MAX_VALUE }
            return results
                .map { suggestion ->
                    if (suggestion.distanceMeters == null) {
                        suggestion.copy(distanceMeters = near.distanceTo(suggestion.location))
                    } else {
                        suggestion
                    }
                }
                .filter { (it.distanceMeters ?: Double.MAX_VALUE) <= maxDistanceMeters }
                .sortedBy { it.distanceMeters ?: Double.MAX_VALUE }
        }
    }
}
