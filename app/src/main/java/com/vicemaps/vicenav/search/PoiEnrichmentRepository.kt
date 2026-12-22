package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.i18n.L10n
import com.vicemaps.vicenav.net.ViceHttp
import com.vicemaps.vicenav.net.getText
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.cos

/**
 * Keyless open-data enrichment for a tapped POI:
 * - photos of the place from Wikimedia Commons (article/Files named after the place), otherwise
 *   street-level photos from Panoramax, otherwise nearby Wikimedia Commons photos,
 * - a short info summary from the nearest Wikipedia article in the app language, or in Italian,
 * - open reviews from Mangrove (reviews near the POI, filtered by place name or very close).
 *
 * Every source is best effort: any failure returns an empty value so the card still shows
 * what is available.
 */
class PoiEnrichmentRepository(
    private val client: OkHttpClient = enrichmentClient,
    private val commonsEndpoint: HttpUrl = "https://commons.wikimedia.org/w/api.php".toHttpUrl(),
    private val wikipediaApiEndpoint: HttpUrl = "https://it.wikipedia.org/w/api.php".toHttpUrl(),
    private val wikipediaSummaryEndpoint: HttpUrl = "https://it.wikipedia.org/api/rest_v1/page/summary/".toHttpUrl(),
    private val mangroveEndpoint: HttpUrl = "https://api.mangrove.reviews/reviews".toHttpUrl(),
    private val panoramaxEndpoint: HttpUrl = "https://api.panoramax.xyz/api/search".toHttpUrl(),
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun enrich(location: GeoPoint, name: String): PoiDetails = coroutineScope {
        val namedCommonsDeferred = async {
            if (name.isBlank()) {
                emptyList()
            } else {
                runCatching {
                    parseCommonsNamePhotos(client.getText(buildCommonsNameSearchUrl(name)), location)
                }.getOrDefault(emptyList())
            }
        }
        val nearbyCommonsDeferred = async {
            runCatching { parseCommonsPhotos(client.getText(buildCommonsUrl(location))) }.getOrDefault(emptyList())
        }
        val panoramaxDeferred = async {
            runCatching { fetchPanoramaxPhotos(location) }.getOrDefault(emptyList())
        }
        val articleDeferred = async {
            runCatching { fetchArticle(location, name) }.getOrNull()
        }
        val reviewsDeferred = async {
            runCatching { fetchReviews(location, name) }.getOrDefault(emptyList())
        }
        val article = articleDeferred.await()
        val photos = selectPhotos(
            name = name,
            article = article,
            named = namedCommonsDeferred.await(),
            nearby = nearbyCommonsDeferred.await(),
            street = panoramaxDeferred.await(),
        )
        PoiDetails(
            article = article,
            photos = photos,
            reviews = reviewsDeferred.await(),
        )
    }

    /**
     * Photos of the place itself (matching Wikipedia article or Commons files named after it)
     * come first; otherwise street-level Panoramax photos, which often show shops and their
     * storefronts; nearby Commons photos are the last fallback.
     */
    internal fun selectPhotos(
        name: String,
        article: PoiArticle?,
        named: List<PoiPhoto>,
        nearby: List<PoiPhoto>,
        street: List<PoiPhoto>,
    ): List<PoiPhoto> {
        val articlePhoto = article?.thumbnailUrl?.let { PoiPhoto(thumbUrl = it, pageUrl = article.pageUrl) }
        val direct = buildList {
            if (article != null && articlePhoto != null && namesMatch(name, article.title)) {
                add(articlePhoto)
            }
            addAll(named)
        }
        return when {
            direct.isNotEmpty() -> (direct + nearby).distinctBy { it.thumbUrl }.take(MAX_PHOTOS)
            street.isNotEmpty() -> street
            else -> withArticlePhoto(nearby, article)
        }
    }

    private suspend fun fetchPanoramaxPhotos(location: GeoPoint): List<PoiPhoto> {
        val body = client.getText(buildPanoramaxUrl(location))
        return parsePanoramaxPhotos(body)
    }

    /** Article in the app language; the Italian Wikipedia, richer on Italian places, is the backup. */
    private suspend fun fetchArticle(location: GeoPoint, name: String): PoiArticle? {
        for (language in setOf(L10n.current.code, ITALIAN_CODE)) {
            val searchBody = client.getText(buildWikipediaSearchUrl(location, language))
            val title = pickWikipediaTitle(parseWikipediaCandidates(searchBody), name) ?: continue
            return parseArticleSummary(client.getText(buildWikipediaSummaryUrl(title, language)))
        }
        return null
    }

    /** Same Wikipedia endpoint on the site of [language]. */
    private fun HttpUrl.inLanguage(language: String): HttpUrl =
        if (host == "$ITALIAN_CODE.wikipedia.org") newBuilder().host("$language.wikipedia.org").build() else this

    private suspend fun fetchReviews(location: GeoPoint, name: String): List<PoiReview> {
        val body = client.getText(buildReviewsUrl(location))
        return parseReviews(body, location, name)
    }

    internal fun buildCommonsUrl(location: GeoPoint): HttpUrl =
        commonsEndpoint.newBuilder()
            .addQueryParameter("action", "query")
            .addQueryParameter("format", "json")
            .addQueryParameter("generator", "geosearch")
            .addQueryParameter("ggscoord", formatPipeCoord(location))
            .addQueryParameter("ggsradius", PHOTO_RADIUS_METERS.toString())
            .addQueryParameter("ggslimit", (MAX_PHOTOS + 2).toString())
            .addQueryParameter("ggsnamespace", "6")
            .addQueryParameter("prop", "imageinfo")
            .addQueryParameter("iiprop", "url|mime")
            .addQueryParameter("iiurlwidth", "640")
            .build()

    internal fun buildCommonsNameSearchUrl(name: String): HttpUrl =
        commonsEndpoint.newBuilder()
            .addQueryParameter("action", "query")
            .addQueryParameter("format", "json")
            .addQueryParameter("generator", "search")
            .addQueryParameter("gsrsearch", "\"${name.replace('\"', ' ').trim()}\" filetype:bitmap")
            .addQueryParameter("gsrnamespace", "6")
            .addQueryParameter("gsrlimit", "8")
            .addQueryParameter("prop", "imageinfo|coordinates")
            .addQueryParameter("iiprop", "url|mime")
            .addQueryParameter("iiurlwidth", "640")
            .addQueryParameter("colimit", "max")
            .build()

    internal fun buildPanoramaxUrl(location: GeoPoint): HttpUrl {
        val dLat = PANORAMAX_RADIUS_METERS / METERS_PER_DEGREE
        val dLon = PANORAMAX_RADIUS_METERS /
            (METERS_PER_DEGREE * cos(Math.toRadians(location.lat)).coerceAtLeast(0.01))
        val bbox = String.format(
            Locale.US,
            "%.6f,%.6f,%.6f,%.6f",
            location.lon - dLon,
            location.lat - dLat,
            location.lon + dLon,
            location.lat + dLat,
        )
        return panoramaxEndpoint.newBuilder()
            .addQueryParameter("bbox", bbox)
            .addQueryParameter("limit", MAX_PHOTOS.toString())
            .build()
    }

    internal fun buildWikipediaSearchUrl(location: GeoPoint, language: String = ITALIAN_CODE): HttpUrl =
        wikipediaApiEndpoint.inLanguage(language).newBuilder()
            .addQueryParameter("action", "query")
            .addQueryParameter("format", "json")
            .addQueryParameter("list", "geosearch")
            .addQueryParameter("gscoord", formatPipeCoord(location))
            .addQueryParameter("gsradius", ARTICLE_RADIUS_METERS.toString())
            .addQueryParameter("gslimit", "5")
            .build()

    internal fun buildWikipediaSummaryUrl(title: String, language: String = ITALIAN_CODE): HttpUrl =
        wikipediaSummaryEndpoint.inLanguage(language).newBuilder()
            .addPathSegment(title.replace(' ', '_'))
            .build()

    internal fun buildReviewsUrl(location: GeoPoint): HttpUrl =
        mangroveEndpoint.newBuilder()
            .addQueryParameter("sub", "geo:${formatGeoCoord(location)}?u=$REVIEW_RADIUS_METERS")
            .addQueryParameter("limit", "20")
            .build()

    internal fun parseCommonsPhotos(body: String): List<PoiPhoto> = parseCommonsPages(body)

    /** Keeps only named Commons files whose own coordinates are close to the POI. */
    internal fun parseCommonsNamePhotos(body: String, location: GeoPoint): List<PoiPhoto> =
        parseCommonsPages(body) { page ->
            val coords = (page["coordinates"] as? JsonArray)?.firstOrNull() as? JsonObject
                ?: return@parseCommonsPages false
            val lat = coords["lat"]?.jsonPrimitive?.doubleOrNull ?: return@parseCommonsPages false
            val lon = coords["lon"]?.jsonPrimitive?.doubleOrNull ?: return@parseCommonsPages false
            GeoPoint(lat, lon).distanceTo(location) <= COMMONS_NAME_RADIUS_METERS
        }

    private fun parseCommonsPages(body: String, accept: (JsonObject) -> Boolean = { true }): List<PoiPhoto> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        val pages = root["query"]?.jsonObject?.get("pages") ?: return emptyList()
        val pageObjects: List<JsonObject> = when (pages) {
            is JsonObject -> pages.values.mapNotNull { it as? JsonObject }
            is JsonArray -> pages.mapNotNull { it as? JsonObject }
            else -> emptyList()
        }
        return pageObjects.mapNotNull { page ->
            if (!accept(page)) return@mapNotNull null
            val info = page["imageinfo"]?.jsonArray?.firstOrNull()?.jsonObject ?: return@mapNotNull null
            val mime = info["mime"]?.jsonPrimitive?.content?.lowercase(Locale.ROOT)
            if (mime != null && mime !in ALLOWED_MIMES) return@mapNotNull null
            val thumb = info["thumburl"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                ?: info["url"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val pageUrl = info["descriptionurl"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            PoiPhoto(thumbUrl = thumb, pageUrl = pageUrl)
        }
            .distinctBy { it.thumbUrl }
            .take(MAX_PHOTOS)
    }

    /** Street-level photos from the Panoramax open federation; 360 panoramas are skipped. */
    internal fun parsePanoramaxPhotos(body: String): List<PoiPhoto> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        val features = root["features"] as? JsonArray ?: return emptyList()
        return features.mapNotNull { element ->
            val feature = element as? JsonObject ?: return@mapNotNull null
            val projection = ((feature["properties"] as? JsonObject)?.get("geovisio:proj") as? JsonPrimitive)?.content
            if (projection == "equirectangular") return@mapNotNull null
            val id = feature["id"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val thumb = ((feature["assets"] as? JsonObject)?.get("thumb") as? JsonObject)
                ?.get("href")?.jsonPrimitive?.content
                ?.takeIf { it.startsWith("https://") }
                ?: return@mapNotNull null
            PoiPhoto(
                thumbUrl = thumb,
                pageUrl = PANORAMAX_VIEWER_URL + id,
                source = PoiPhotoSource.PANORAMAX,
            )
        }
            .distinctBy { it.thumbUrl }
            .take(MAX_PHOTOS)
    }

    internal fun parseWikipediaCandidates(body: String): List<WikiCandidate> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        val results = root["query"]?.jsonObject?.get("geosearch") as? JsonArray ?: return emptyList()
        return results.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val title = obj["title"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val dist = obj["dist"]?.jsonPrimitive?.doubleOrNull ?: Double.MAX_VALUE
            WikiCandidate(title = title, distanceMeters = dist)
        }
    }

    internal fun pickWikipediaTitle(candidates: List<WikiCandidate>, name: String): String? {
        if (candidates.isEmpty()) return null
        val matched = candidates.filter { namesMatch(name, it.title) }.minByOrNull { it.distanceMeters }
        if (matched != null) return matched.title
        val nearest = candidates.minByOrNull { it.distanceMeters } ?: return null
        return nearest.title.takeIf { nearest.distanceMeters <= ARTICLE_SAME_SPOT_METERS }
    }

    internal fun parseArticleSummary(body: String): PoiArticle? {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val type = root["type"]?.jsonPrimitive?.content
        if (type == "disambiguation") return null
        val title = root["title"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: return null
        val extract = root["extract"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (extract.isEmpty()) return null
        val description = root["description"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
        val thumbnail = root["thumbnail"]?.jsonObject?.get("source")?.jsonPrimitive?.content
            ?.takeIf { it.isNotBlank() }
        val pageUrl = root["content_urls"]?.jsonObject?.get("desktop")?.jsonObject
            ?.get("page")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        return PoiArticle(
            title = title,
            description = description,
            extract = extract,
            pageUrl = pageUrl,
            thumbnailUrl = thumbnail,
        )
    }

    internal fun parseReviews(body: String, location: GeoPoint, name: String): List<PoiReview> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        val reviews = root["reviews"] as? JsonArray ?: return emptyList()
        return reviews.mapNotNull { element ->
            val wrapper = element as? JsonObject ?: return@mapNotNull null
            val payload = (wrapper["payload"] as? JsonObject)
                ?: (wrapper["jwt"]?.jsonPrimitive?.content?.let(::decodeJwtPayload))
                ?: return@mapNotNull null
            val opinion = payload["opinion"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (opinion.isEmpty()) return@mapNotNull null
            val subject = payload["sub"]?.jsonPrimitive?.content.orEmpty()
            val subjectLocation = parseGeoSubject(subject)
            val subjectName = subject.substringAfter("?q=", "").substringBefore('&').takeIf { it.isNotBlank() }
                ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
            val distance = subjectLocation?.distanceTo(location)
            val keep = when {
                subjectName != null -> namesMatch(name, subjectName) &&
                    (distance == null || distance <= REVIEW_NAME_RADIUS_METERS)
                else -> distance == null || distance <= REVIEW_SAME_SPOT_METERS
            }
            if (!keep) return@mapNotNull null
            val rating = payload["rating"]?.jsonPrimitive?.doubleOrNull?.let { (it / 20.0).toFloat().coerceIn(0f, 5f) }
            val metadata = payload["metadata"] as? JsonObject
            val author = metadata?.get("nickname")?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
            val timestamp = payload["iat"]?.jsonPrimitive?.longOrNull ?: 0L
            PoiReview(
                author = author,
                rating = rating,
                opinion = opinion,
                timestampSeconds = timestamp,
            )
        }
            .sortedByDescending { it.timestampSeconds }
            .take(MAX_REVIEWS)
    }

    private fun decodeJwtPayload(jwt: String): JsonObject? = runCatching {
        val encoded = jwt.split('.').getOrNull(1) ?: return null
        val bytes = java.util.Base64.getUrlDecoder().decode(encoded)
        json.parseToJsonElement(bytes.decodeToString()).jsonObject
    }.getOrNull()

    private fun parseGeoSubject(subject: String): GeoPoint? {
        if (!subject.startsWith("geo:")) return null
        val coords = subject.removePrefix("geo:").substringBefore('?').split(',')
        val lat = coords.getOrNull(0)?.trim()?.toDoubleOrNull() ?: return null
        val lon = coords.getOrNull(1)?.trim()?.toDoubleOrNull() ?: return null
        return GeoPoint(lat, lon)
    }

    private fun withArticlePhoto(photos: List<PoiPhoto>, article: PoiArticle?): List<PoiPhoto> {
        val thumb = article?.thumbnailUrl ?: return photos
        val articlePhoto = PoiPhoto(thumbUrl = thumb, pageUrl = article.pageUrl)
        return (listOf(articlePhoto) + photos)
            .distinctBy { it.thumbUrl }
            .take(MAX_PHOTOS)
    }

    private fun formatPipeCoord(location: GeoPoint): String =
        String.format(Locale.US, "%.5f", location.lat) + "|" + String.format(Locale.US, "%.5f", location.lon)

    private fun formatGeoCoord(location: GeoPoint): String =
        String.format(Locale.US, "%.5f", location.lat) + "," + String.format(Locale.US, "%.5f", location.lon)

    internal companion object {
        const val MAX_PHOTOS = 6
        const val MAX_REVIEWS = 4
        const val PHOTO_RADIUS_METERS = 60
        const val COMMONS_NAME_RADIUS_METERS = 100.0
        const val PANORAMAX_RADIUS_METERS = 100.0
        const val ARTICLE_RADIUS_METERS = 150
        const val ARTICLE_SAME_SPOT_METERS = 35.0
        const val REVIEW_RADIUS_METERS = 100
        const val REVIEW_NAME_RADIUS_METERS = 120.0
        const val REVIEW_SAME_SPOT_METERS = 40.0
        private const val ITALIAN_CODE = "it"
        private const val METERS_PER_DEGREE = 111_320.0
        private const val PANORAMAX_VIEWER_URL = "https://api.panoramax.xyz/#focus=pic&pic="
        private val ALLOWED_MIMES = setOf("image/jpeg", "image/png", "image/webp", "image/gif")
        private val STOPWORDS = setOf(
            "di", "del", "della", "delle", "dello", "dei", "degli", "il", "lo", "la", "le", "gli",
            "un", "una", "uno", "the", "of", "and", "a", "an", "in", "da", "al", "alla", "to",
            "dell", "all", "nell", "dall",
        )

        /** Words naming a kind of place: they never identify one place on their own. */
        private val GENERIC_WORDS = setOf(
            "ristorante", "trattoria", "osteria", "pizzeria", "bar", "caffe", "caffetteria", "cafe", "pub",
            "gelateria", "pasticceria", "panificio", "panetteria", "restaurant", "coffee",
            "hotel", "albergo", "ostello", "negozio", "supermercato", "market", "supermarket", "shop", "store",
            "farmacia", "ospedale", "clinica", "pharmacy", "hospital", "officina", "parcheggio", "stazione",
            "fermata", "station", "banca", "bank", "palestra", "cinema", "teatro", "theatre", "theater",
            "museo", "museum", "chiesa", "basilica", "cattedrale", "parrocchia", "santuario", "cappella",
            "church", "scuola", "istituto", "school", "parco", "giardino", "giardini", "park",
            "piazza", "via", "corso", "palazzo", "villa", "castello", "torre", "ponte", "centro",
        )

        val enrichmentClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .callTimeout(15, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    chain.proceed(
                        chain.request().newBuilder().header("User-Agent", ViceHttp.USER_AGENT).build(),
                    )
                }
                .build()
        }

        /**
         * True when the two names mean the same place (accent/case/punctuation insensitive): every
         * distinctive word of the shorter name is in the other one. A shared generic word
         * ("ristorante", "chiesa") is not enough.
         */
        internal fun namesMatch(left: String, right: String): Boolean {
            val a = tokens(left)
            val b = tokens(right)
            if (a.isEmpty() || b.isEmpty()) return false
            if (a == b) return true
            val distinctiveA = a.filterTo(HashSet()) { it.length >= 2 && it !in GENERIC_WORDS }
            val distinctiveB = b.filterTo(HashSet()) { it.length >= 2 && it !in GENERIC_WORDS }
            if (distinctiveA.isEmpty() || distinctiveB.isEmpty()) return false
            return distinctiveA.containsAll(distinctiveB) || distinctiveB.containsAll(distinctiveA)
        }

        private fun tokens(raw: String): Set<String> {
            val cleaned = Normalizer.normalize(raw, Normalizer.Form.NFD)
                .replace(Regex("\\p{M}+"), "")
                .lowercase(Locale.ROOT)
                .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
                .trim()
            if (cleaned.isEmpty()) return emptySet()
            return cleaned.split(' ')
                .filter { it.isNotEmpty() && it !in STOPWORDS }
                .toSet()
        }
    }
}

internal data class WikiCandidate(val title: String, val distanceMeters: Double)
