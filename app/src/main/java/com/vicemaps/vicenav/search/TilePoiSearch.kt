package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.map.PoiCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.tan

/**
 * One POI read from the `poi` layer of an OpenMapTiles vector tile: the same features the map
 * draws as icons, unnamed ones included.
 *
 * @property osmRef OSM element (`N123`, `W45`, `R6`) decoded from the tile feature id
 */
data class TilePoi(
    val osmRef: String?,
    val name: String?,
    val className: String,
    val subclass: String,
    val location: GeoPoint,
)

/** Slippy-map tile helpers (Web Mercator). */
internal object TileMath {
    fun tileX(lon: Double, z: Int): Int {
        val n = 1 shl z
        return floor((lon + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1)
    }

    fun tileY(lat: Double, z: Int): Int {
        val n = 1 shl z
        val rad = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        return floor((1.0 - ln(tan(rad) + 1.0 / kotlin.math.cos(rad)) / PI) / 2.0 * n).toInt().coerceIn(0, n - 1)
    }

    fun lon(x: Double, z: Int): Double = x / (1 shl z) * 360.0 - 180.0

    fun lat(y: Double, z: Int): Double = Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * y / (1 shl z)))))
}

/**
 * Minimal Mapbox Vector Tile reader that extracts only the `poi` layer points.
 * Feature ids follow the OpenMapTiles/Planetiler scheme `osmId * 10 + (1 node, 2 way, 3 relation)`.
 */
object MvtPoiDecoder {
    private const val POI_LAYER = "poi"

    fun decode(raw: ByteArray, z: Int, x: Int, y: Int): List<TilePoi> {
        val bytes = if (raw.size > 2 && raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte()) {
            GZIPInputStream(ByteArrayInputStream(raw)).use { it.readBytes() }
        } else {
            raw
        }
        val reader = ProtoReader(bytes, 0, bytes.size)
        while (reader.hasMore()) {
            val (field, wire) = reader.key()
            if (field == 3 && wire == 2) {
                val layer = reader.sub()
                decodeLayer(layer, z, x, y)?.let { return it }
            } else {
                reader.skip(wire)
            }
        }
        return emptyList()
    }

    private class RawFeature(val id: Long?, val tags: IntArray, val geometry: IntArray)

    private fun decodeLayer(layer: ProtoReader, z: Int, x: Int, y: Int): List<TilePoi>? {
        var name: String? = null
        var extent = 4096
        val keys = ArrayList<String>()
        val values = ArrayList<String?>()
        val features = ArrayList<RawFeature>()
        while (layer.hasMore()) {
            val (field, wire) = layer.key()
            when {
                field == 1 && wire == 2 -> name = layer.string()
                field == 3 && wire == 2 -> keys.add(layer.string())
                field == 4 && wire == 2 -> values.add(readValue(layer.sub()))
                field == 5 && wire == 0 -> extent = layer.varint().toInt()
                field == 2 && wire == 2 -> features.add(readFeature(layer.sub()))
                else -> layer.skip(wire)
            }
            // Skip non-POI layers early once their name is known (name comes first in practice).
            if (name != null && name != POI_LAYER) return null
        }
        if (name != POI_LAYER) return null
        val result = ArrayList<TilePoi>(features.size)
        for (feature in features) {
            val point = firstPoint(feature.geometry) ?: continue
            var poiName: String? = null
            var latinName: String? = null
            var className: String? = null
            var subclass: String? = null
            var i = 0
            while (i + 1 < feature.tags.size) {
                val key = keys.getOrNull(feature.tags[i])
                val value = values.getOrNull(feature.tags[i + 1])
                when (key) {
                    "name" -> poiName = value
                    "name:latin" -> latinName = value
                    "class" -> className = value
                    "subclass" -> subclass = value
                }
                i += 2
            }
            val cls = className ?: continue
            val px = x + point.first.toDouble() / extent
            val py = y + point.second.toDouble() / extent
            result.add(
                TilePoi(
                    osmRef = feature.id?.let(::osmRefFor),
                    name = (poiName ?: latinName)?.trim()?.takeIf { it.isNotEmpty() },
                    className = cls,
                    subclass = subclass ?: cls,
                    location = GeoPoint(TileMath.lat(py, z), TileMath.lon(px, z)),
                ),
            )
        }
        return result
    }

    internal fun osmRefFor(featureId: Long): String? {
        val prefix = when (featureId % 10) {
            1L -> "N"
            2L -> "W"
            3L -> "R"
            else -> return null
        }
        return "$prefix${featureId / 10}"
    }

    private fun readFeature(reader: ProtoReader): RawFeature {
        var id: Long? = null
        var tags = IntArray(0)
        var geometry = IntArray(0)
        while (reader.hasMore()) {
            val (field, wire) = reader.key()
            when {
                field == 1 && wire == 0 -> id = reader.varint()
                field == 2 && wire == 2 -> tags = reader.packed()
                field == 4 && wire == 2 -> geometry = reader.packed()
                else -> reader.skip(wire)
            }
        }
        return RawFeature(id, tags, geometry)
    }

    private fun readValue(reader: ProtoReader): String? {
        var text: String? = null
        while (reader.hasMore()) {
            val (field, wire) = reader.key()
            if (field == 1 && wire == 2) text = reader.string() else reader.skip(wire)
        }
        return text
    }

    /** First MoveTo of a point geometry, in tile extent units. */
    private fun firstPoint(geometry: IntArray): Pair<Int, Int>? {
        if (geometry.size < 3) return null
        val command = geometry[0]
        if (command and 0x7 != 1 || command shr 3 < 1) return null
        return zigzag(geometry[1]) to zigzag(geometry[2])
    }

    private fun zigzag(n: Int): Int = (n ushr 1) xor -(n and 1)

    private class ProtoReader(private val bytes: ByteArray, private var pos: Int, private val end: Int) {
        fun hasMore(): Boolean = pos < end

        fun key(): Pair<Int, Int> {
            val k = varint().toInt()
            return (k ushr 3) to (k and 0x7)
        }

        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (pos < end) {
                val b = bytes[pos++].toInt()
                result = result or ((b and 0x7f).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
            return result
        }

        fun sub(): ProtoReader {
            val length = varint().toInt()
            val start = pos
            pos = (pos + length).coerceAtMost(end)
            return ProtoReader(bytes, start, pos)
        }

        fun string(): String {
            val length = varint().toInt()
            val text = String(bytes, pos, length.coerceAtMost(end - pos), Charsets.UTF_8)
            pos = (pos + length).coerceAtMost(end)
            return text
        }

        fun packed(): IntArray {
            val inner = sub()
            val out = ArrayList<Int>()
            while (inner.hasMore()) out.add(inner.varint().toInt())
            return out.toIntArray()
        }

        fun skip(wire: Int) {
            when (wire) {
                0 -> varint()
                1 -> pos += 8
                2 -> pos += varint().toInt()
                5 -> pos += 4
                else -> pos = end
            }
            if (pos > end) pos = end
        }
    }
}

/**
 * Typo-tolerant name scoring used to find nearby venues by name ("fradiavlo" → Fradiavolo),
 * like Google Maps. Returns 0 when the name does not match, up to 1 for an exact match.
 */
object PoiNameMatcher {
    fun score(query: String, name: String): Double {
        val q = NearbyCategories.normalize(query)
        val n = NearbyCategories.normalize(name)
        if (q.isEmpty() || n.isEmpty()) return 0.0
        if (n == q) return 1.0
        if (n.startsWith(q)) return 0.95
        val qCompact = q.replace(" ", "")
        val nCompact = n.replace(" ", "")
        if (nCompact == qCompact) return 0.97
        if (nCompact.startsWith(qCompact)) return 0.93
        val nameTokens = n.split(' ')
        if (q.length >= 3 && nameTokens.any { it.startsWith(q) }) return 0.9
        if (q.length >= 4 && n.contains(q)) return 0.82
        if (qCompact.length >= 5 && nCompact.contains(qCompact)) return 0.8

        val queryTokens = q.split(' ').filter { it.length >= 2 }
        if (queryTokens.isEmpty()) return 0.0
        var total = 0.0
        for (token in queryTokens) {
            val best = nameTokens.maxOfOrNull { tokenScore(token, it) } ?: 0.0
            if (best == 0.0) return 0.0
            total += best
        }
        return total / queryTokens.size * 0.88
    }

    private fun tokenScore(token: String, word: String): Double {
        if (word == token) return 1.0
        if (token.length >= 2 && word.startsWith(token)) return 0.92
        val allowed = when {
            token.length <= 3 -> 0
            token.length <= 5 -> 1
            token.length <= 9 -> 2
            else -> 3
        }
        if (allowed == 0) return 0.0
        if (NearbyCategories.editDistance(token, word) <= allowed) return 0.8
        // Partially typed word with a typo: compare against the start of the name word.
        if (word.length > token.length) {
            val head = word.substring(0, token.length)
            if (NearbyCategories.editDistance(token, head) <= allowed.coerceAtMost(1)) return 0.72
        }
        return 0.0
    }
}

/**
 * Searches the POIs of the map's own vector tiles around a point: every place that has an icon on
 * the map can be found, nearest first, with no rate limit. Tiles come from [fetchTile] (the app
 * reads them through the offline map cache, so areas already seen or downloaded work offline)
 * and decoded tiles are kept in a small in-memory LRU.
 */
class TilePoiSource(
    private val fetchTile: suspend (z: Int, x: Int, y: Int) -> ByteArray?,
    private val zoom: Int = TILE_ZOOM,
) {
    private val decoded = object : LinkedHashMap<Long, List<TilePoi>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, List<TilePoi>>?): Boolean =
            size > MAX_CACHED_TILES
    }
    private val downloadGate = Semaphore(MAX_PARALLEL_DOWNLOADS)

    /**
     * POIs in the (2 * [ring] + 1)² tiles around [center]. Throws only when no tile at all could
     * be read (offline in an uncached area), so callers can fall back to online geocoders.
     */
    suspend fun poisAround(center: GeoPoint, ring: Int): List<TilePoi> = coroutineScope {
        val cx = TileMath.tileX(center.lon, zoom)
        val cy = TileMath.tileY(center.lat, zoom)
        val max = (1 shl zoom) - 1
        val coords = buildList {
            for (dy in -ring..ring) for (dx in -ring..ring) {
                val tx = cx + dx
                val ty = cy + dy
                if (tx in 0..max && ty in 0..max) add(tx to ty)
            }
        }
        val tiles = coords.map { (tx, ty) -> async { loadTile(tx, ty) } }.awaitAll()
        if (tiles.all { it == null }) throw IllegalStateException("No map tiles available")
        tiles.filterNotNull().flatten()
    }

    private suspend fun loadTile(x: Int, y: Int): List<TilePoi>? {
        val key = (x.toLong() shl 32) or y.toLong()
        synchronized(decoded) { decoded[key] }?.let { return it }
        val bytes = try {
            downloadGate.withPermit { fetchTile(zoom, x, y) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return null
        val pois = withContext(Dispatchers.Default) {
            runCatching { MvtPoiDecoder.decode(bytes, zoom, x, y) }.getOrNull()
        } ?: return null
        synchronized(decoded) { decoded[key] = pois }
        return pois
    }

    /**
     * Places of [categories] around [center], nearest first. The tile under the user comes first
     * (usually already cached by the map) and is published to [onPartial]; then the ring grows
     * (≈5 km, 8.5 km, 12 km wide at mid latitudes) until at least [minResults] places are found.
     */
    suspend fun searchCategories(
        categories: List<NearbyPlaceCategory>,
        center: GeoPoint,
        limit: Int,
        minResults: Int = MIN_CATEGORY_RESULTS,
        onPartial: suspend (List<PlaceSuggestion>) -> Unit = {},
    ): List<PlaceSuggestion> {
        var found = emptyList<PlaceSuggestion>()
        for (ring in RINGS) {
            val pois = try {
                poisAround(center, ring)
            } catch (missing: IllegalStateException) {
                if (ring == 0) continue else throw missing
            }
            found = withContext(Dispatchers.Default) {
                pois.asSequence()
                    .filter { poi -> categories.any { it.matchesTilePoi(poi) } }
                    .map { it.toSuggestion(center) }
                    .distinctBy { it.id }
                    .sortedBy { it.distanceMeters }
                    .take(limit)
                    .toList()
            }
            if (ring == 0) {
                if (found.isNotEmpty()) onPartial(found)
                continue
            }
            if (found.size >= minResults.coerceAtMost(limit)) break
        }
        return found
    }

    /** Named places around [center] whose name matches [query] despite typos, best first. */
    suspend fun searchByName(query: String, center: GeoPoint, limit: Int): List<ScoredSuggestion> {
        val pois = poisAround(center, NAME_RING)
        return withContext(Dispatchers.Default) {
            pois.asSequence()
                .filter { it.name != null }
                .mapNotNull { poi ->
                    val score = PoiNameMatcher.score(query, poi.name!!)
                    if (score < MIN_NAME_SCORE) null else ScoredSuggestion(poi.toSuggestion(center), score)
                }
                .distinctBy { it.suggestion.id }
                // Strong matches first, then nearest; a weak match far away ranks below.
                .sortedWith(
                    compareByDescending<ScoredSuggestion> { (it.score * 10).toInt() }
                        .thenBy { it.suggestion.distanceMeters },
                )
                .take(limit)
                .toList()
        }
    }

    data class ScoredSuggestion(val suggestion: PlaceSuggestion, val score: Double)

    companion object {
        const val TILE_ZOOM = 14
        private const val MAX_CACHED_TILES = 80
        private const val MAX_PARALLEL_DOWNLOADS = 6
        private const val MIN_CATEGORY_RESULTS = 12
        private const val NAME_RING = 1
        internal const val MIN_NAME_SCORE = 0.7
        private val RINGS = listOf(0, 1, 2, 3)

        /** Italian labels for map POI subclasses (shown under the name and for unnamed places). */
        private val SUBCLASS_LABELS = mapOf(
            "restaurant" to "Ristorante", "fast_food" to "Fast food", "food_court" to "Area ristoro",
            "cafe" to "Caffetteria", "bar" to "Bar", "pub" to "Pub", "nightclub" to "Discoteca",
            "ice_cream" to "Gelateria", "bakery" to "Panetteria", "pastry" to "Pasticceria",
            "confectionery" to "Pasticceria", "supermarket" to "Supermercato", "convenience" to "Alimentari",
            "greengrocer" to "Fruttivendolo", "butcher" to "Macelleria", "tobacco" to "Tabaccheria",
            "newsagent" to "Edicola", "kiosk" to "Edicola", "books" to "Libreria", "hardware" to "Ferramenta",
            "doityourself" to "Bricolage", "florist" to "Fiorista", "optician" to "Ottico",
            "laundry" to "Lavanderia", "dry_cleaning" to "Lavanderia", "clothes" to "Abbigliamento",
            "shoes" to "Calzature", "electronics" to "Elettronica", "mobile_phone" to "Telefonia",
            "hairdresser" to "Parrucchiere", "beauty" to "Estetista", "hotel" to "Hotel", "motel" to "Motel",
            "guest_house" to "B&B", "hostel" to "Ostello", "fuel" to "Distributore",
            "charging_station" to "Colonnina di ricarica", "car_wash" to "Autolavaggio", "parking" to "Parcheggio",
            "car_repair" to "Officina", "pharmacy" to "Farmacia", "chemist" to "Farmacia",
            "hospital" to "Ospedale", "clinic" to "Clinica", "doctors" to "Medico", "dentist" to "Dentista",
            "veterinary" to "Veterinario", "bank" to "Banca", "atm" to "Bancomat", "police" to "Polizia",
            "post_office" to "Ufficio postale", "fitness_centre" to "Palestra", "sports_centre" to "Centro sportivo",
            "cinema" to "Cinema", "theatre" to "Teatro", "museum" to "Museo", "gallery" to "Galleria d'arte",
            "park" to "Parco", "garden" to "Giardino", "school" to "Scuola", "kindergarten" to "Asilo",
            "toilets" to "Bagni pubblici", "bus_stop" to "Fermata autobus", "station" to "Stazione",
            "halt" to "Stazione", "tram_stop" to "Fermata tram", "christian" to "Chiesa", "muslim" to "Moschea",
            "jewish" to "Sinagoga",
        )

        private val CLASS_LABELS = mapOf("place_of_worship" to "Luogo di culto")

        internal fun TilePoi.toSuggestion(near: GeoPoint): PlaceSuggestion {
            val match = PoiCatalog.resolve(subclass, className)
            val label = SUBCLASS_LABELS[subclass]
                ?: CLASS_LABELS[className]
                ?: match?.category?.label
                ?: subclass.replace('_', ' ').replaceFirstChar { it.uppercase() }
            val title = name ?: label
            return PlaceSuggestion(
                id = osmRef ?: "T${location.lat},${location.lon}",
                title = title,
                subtitle = label,
                location = location,
                distanceMeters = near.distanceTo(location),
                iconId = match?.category?.iconId,
            )
        }
    }
}
