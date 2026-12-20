package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.net.ViceHttp
import com.vicemaps.vicenav.net.getText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap

/**
 * Looks up OpenStreetMap `opening_hours` for search results through Nominatim `/lookup`
 * (up to [BATCH_SIZE] places per request, shared one-request-per-second throttle). Answers are
 * cached for the session, including places that have no hours, so each place is asked once.
 */
class OpeningHoursRepository(
    private val client: OkHttpClient = ViceHttp.client,
    private val endpoint: HttpUrl = "https://nominatim.openstreetmap.org/lookup".toHttpUrl(),
) {
    private val cache = ConcurrentHashMap<String, String>()

    /** Hours text by OSM ref (`N123`, `W45`); places without hours map to `null`. */
    suspend fun hoursFor(refs: List<String>): Map<String, String?> {
        val valid = refs.filter { OSM_REF.matches(it) }.distinct()
        val missing = valid.filter { !cache.containsKey(it) }
        for (batch in missing.chunked(BATCH_SIZE)) {
            val body = NominatimClient.throttled { client.getText(buildUrl(batch)) }
            val found = withContext(Dispatchers.Default) { parse(body) }
            for (ref in batch) cache[ref] = found[ref].orEmpty()
        }
        return valid.associateWith { ref -> cache[ref]?.takeIf { it.isNotEmpty() } }
    }

    internal fun buildUrl(refs: List<String>): HttpUrl = endpoint.newBuilder()
        .addQueryParameter("osm_ids", refs.joinToString(","))
        .addQueryParameter("format", "jsonv2")
        .addQueryParameter("extratags", "1")
        .addQueryParameter("addressdetails", "0")
        .build()

    companion object {
        const val BATCH_SIZE = 50
        private val OSM_REF = Regex("^[NWR]\\d+$")
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; isLenient = true }

        /** `opening_hours` by OSM ref from a Nominatim `/lookup` answer. */
        internal fun parse(body: String): Map<String, String> =
            json.decodeFromString<List<LookupPlace>>(body).mapNotNull { place ->
                val prefix = when (place.osmType) {
                    "node" -> "N"
                    "way" -> "W"
                    "relation" -> "R"
                    else -> return@mapNotNull null
                }
                val hours = place.extratags?.get("opening_hours")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                "$prefix${place.osmId ?: return@mapNotNull null}" to hours
            }.toMap()
    }
}

@Serializable
internal data class LookupPlace(
    @SerialName("osm_type") val osmType: String? = null,
    @SerialName("osm_id") val osmId: Long? = null,
    val extratags: Map<String, String?>? = null,
)
