package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.ui.drive.DriveViewModel
import com.vicemaps.vicenav.i18n.EnglishTexts
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream

class TilePoiSearchTest {
    private data class FakePoi(val id: Long, val name: String?, val cls: String, val subclass: String, val px: Int, val py: Int)

    /** Encodes a minimal gzip'd vector tile with a `water` layer and a `poi` layer. */
    private fun tile(pois: List<FakePoi>): ByteArray {
        fun varint(out: ByteArrayOutputStream, value: Long) {
            var v = value
            while (v and 0x7fL.inv() != 0L) {
                out.write(((v and 0x7f) or 0x80).toInt())
                v = v ushr 7
            }
            out.write(v.toInt())
        }
        fun bytesField(out: ByteArrayOutputStream, field: Int, data: ByteArray) {
            varint(out, ((field shl 3) or 2).toLong())
            varint(out, data.size.toLong())
            out.write(data)
        }
        fun zigzag(n: Int): Long = ((n shl 1) xor (n shr 31)).toLong()

        val keys = listOf("name", "class", "subclass")
        val values = ArrayList<String>()
        fun valueIndex(text: String): Int = values.indexOf(text).takeIf { it >= 0 } ?: values.run { add(text); lastIndex }

        val poiLayer = ByteArrayOutputStream()
        bytesField(poiLayer, 1, "poi".toByteArray())
        for (poi in pois) {
            val feature = ByteArrayOutputStream()
            varint(feature, (1 shl 3).toLong())
            varint(feature, poi.id)
            val tags = ByteArrayOutputStream()
            if (poi.name != null) { varint(tags, 0); varint(tags, valueIndex(poi.name).toLong()) }
            varint(tags, 1); varint(tags, valueIndex(poi.cls).toLong())
            varint(tags, 2); varint(tags, valueIndex(poi.subclass).toLong())
            bytesField(feature, 2, tags.toByteArray())
            varint(feature, (3 shl 3).toLong()); varint(feature, 1)
            val geometry = ByteArrayOutputStream()
            varint(geometry, ((1 shl 3) or 1).toLong())
            varint(geometry, zigzag(poi.px))
            varint(geometry, zigzag(poi.py))
            bytesField(feature, 4, geometry.toByteArray())
            bytesField(poiLayer, 2, feature.toByteArray())
        }
        keys.forEach { bytesField(poiLayer, 3, it.toByteArray()) }
        values.forEach { text ->
            val value = ByteArrayOutputStream()
            bytesField(value, 1, text.toByteArray())
            bytesField(poiLayer, 4, value.toByteArray())
        }
        varint(poiLayer, (5 shl 3).toLong()); varint(poiLayer, 4096)

        val water = ByteArrayOutputStream()
        bytesField(water, 1, "water".toByteArray())

        val root = ByteArrayOutputStream()
        bytesField(root, 3, water.toByteArray())
        bytesField(root, 3, poiLayer.toByteArray())
        val zipped = ByteArrayOutputStream()
        GZIPOutputStream(zipped).use { it.write(root.toByteArray()) }
        return zipped.toByteArray()
    }

    private val center = GeoPoint(45.0703, 7.6869)
    private val z = 14
    private val cx = TileMath.tileX(center.lon, z)
    private val cy = TileMath.tileY(center.lat, z)

    private val centerTile = tile(
        listOf(
            FakePoi(20661085351, "Grom", "ice_cream", "ice_cream", 2048, 2048),
            FakePoi(1234561, null, "restaurant", "restaurant", 2100, 2050),
            FakePoi(1234572, "Fradiavolo Pizzeria", "restaurant", "restaurant", 1000, 1000),
            FakePoi(1234581, "Bar Trento", "bar", "bar", 3000, 3000),
            FakePoi(1234591, "Esselunga", "grocery", "supermarket", 500, 3500),
            FakePoi(1234601, "Chiesa di San Carlo", "place_of_worship", "christian", 2500, 1500),
        ),
    )

    private fun source(): TilePoiSource = TilePoiSource(fetchTile = { _, x, y ->
        if (x == cx && y == cy) centerTile else null
    })

    @Test
    fun `decoder reads poi points names classes and osm refs and skips other layers`() {
        val pois = MvtPoiDecoder.decode(centerTile, z, cx, cy)
        assertEquals(6, pois.size)
        val grom = pois.first { it.name == "Grom" }
        assertEquals("N2066108535", grom.osmRef)
        assertEquals("ice_cream", grom.subclass)
        // Middle of the tile is within a tile width (≈1.7 km) of the point used to pick it.
        assertTrue(grom.location.distanceTo(center) < 2_000.0)
        assertEquals("W123457", pois.first { it.name == "Fradiavolo Pizzeria" }.osmRef)
        assertNull(pois.first { it.subclass == "restaurant" && it.name == null }.name)
    }

    @Test
    fun `category search returns every matching icon including unnamed ones nearest first`() = runBlocking {
        val restaurant = NearbyCategories.forQuery("ristorante")!!
        val found = source().searchCategories(listOf(restaurant), center, limit = 10, minResults = 1)
        assertEquals(2, found.size)
        assertEquals("Ristorante", found.first().title) // unnamed POI labelled like its map icon
        assertEquals("poi_restaurant", found.first().iconId)
        assertTrue(found.zipWithNext().all { (a, b) -> a.distanceMeters!! <= b.distanceMeters!! })

        val pizzeria = NearbyCategories.forQuery("pizzeria")!!
        assertEquals(
            listOf("Fradiavolo Pizzeria"),
            source().searchCategories(listOf(pizzeria), center, limit = 10, minResults = 1).map { it.title },
        )
        val church = NearbyCategories.forQuery("chiesa")!!
        assertEquals(1, source().searchCategories(listOf(church), center, limit = 10, minResults = 1).size)
    }

    @Test
    fun `food keyword groups restaurants ice cream and supermarkets`() = runBlocking {
        val found = source().searchCategories(NearbyCategories.forQueryAll("cibo"), center, limit = 10, minResults = 1)
        assertEquals(setOf("Grom", "Ristorante", "Fradiavolo Pizzeria", "Esselunga"), found.map { it.title }.toSet())
    }

    @Test
    fun `name search tolerates typos and partial words`() = runBlocking {
        val hits = source().searchByName("fradiavlo", center, limit = 5)
        assertEquals("Fradiavolo Pizzeria", hits.first().suggestion.title)
        assertTrue(source().searchByName("esselu", center, limit = 5).any { it.suggestion.title == "Esselunga" })
        assertTrue(source().searchByName("xyzzy", center, limit = 5).isEmpty())
    }

    @Test
    fun `instant search answers from preloaded tiles only`() = runBlocking {
        var fetches = 0
        val source = TilePoiSource(fetchTile = { _, x, y ->
            fetches++
            if (x == cx && y == cy) centerTile else null
        })
        assertTrue(source.instantSearch("ristorante", center, 10).isEmpty())
        assertEquals(0, fetches) // instant search never downloads

        source.prefetch(center)
        val afterPrefetch = fetches
        assertEquals(listOf("Ristorante", "Fradiavolo Pizzeria"), source.instantSearch("ristorante", center, 10).map { it.title })
        assertEquals("Grom", source.instantSearch("gro", center, 10).first().title)
        assertEquals("Fradiavolo Pizzeria", source.instantSearch("fradiavlo", center, 10).first().title)
        // A typo in the first letters is outside the name index and found by the full scan.
        assertEquals("Esselunga", source.instantSearch("asselunga", center, 10).first().title)
        // A misspelt keyword with no matching name falls back to the category.
        assertEquals(2, source.instantSearch("ristornte", center, 10).size)
        assertEquals(afterPrefetch, fetches)
        assertEquals(source.tileKeyFor(center), source.tileKeyFor(GeoPoint(center.lat + 0.0001, center.lon)))
    }

    @Test
    fun `partly typed name with a typo is found`() = runBlocking {
        assertEquals("Fradiavolo Pizzeria", source().searchByName("fardia", center, limit = 5).first().suggestion.title)
        // Shorter fragments stay below the threshold: they would match too many names.
        assertTrue(PoiNameMatcher.score("frdia", "Fradiavolo") < TilePoiSource.MIN_NAME_SCORE)
    }

    @Test
    fun `a cancelled search returns at once and its download is reused`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val network = CompletableDeferred<Unit>()
        val fetches = AtomicInteger()
        val source = TilePoiSource(fetchTile = { _, _, _ ->
            fetches.incrementAndGet()
            started.complete(Unit)
            network.await()
            centerTile
        })
        val first = launch { source.poisAround(center, 0) }
        started.await()
        withTimeout(5_000) { first.cancelAndJoin() }
        val second = async { source.poisAround(center, 0) }
        network.complete(Unit)
        assertEquals(6, second.await().size)
        assertEquals(1, fetches.get())
        source.close()
    }

    @Test
    fun `places found in a wider ring are published before the search ends`() = runBlocking {
        val vetTile = tile(listOf(FakePoi(11, "Ambulatorio Blu", "veterinary", "veterinary", 10, 10)))
        val source = TilePoiSource(fetchTile = { _, x, y -> if (x == cx + 1 && y == cy) vetTile else null })
        val partials = ArrayList<List<String>>()
        val found = source.searchCategories(NearbyCategories.forQueryAll("veterinario"), center, limit = 60) { partial ->
            partials.add(partial.map { it.title })
        }
        assertEquals(listOf("Ambulatorio Blu"), found.map { it.title })
        assertEquals(listOf(listOf("Ambulatorio Blu")), partials) // published once, not again for equal rings
    }

    @Test
    fun `few hospitals in the tiles are extended online with wide boxes only`() = runBlocking {
        val hospitalTile = tile(
            listOf(
                FakePoi(11, "Ospedale Vicino", "hospital", "hospital", 2048, 2048),
                FakePoi(21, "Clinica Privata", "hospital", "clinic", 2100, 2050),
            ),
        )
        val answer = (1..5).joinToString(",", "[", "]") { i ->
            """{"lat":"${center.lat + 0.07 + i * 0.001}","lon":"${center.lon}","osm_type":"way","osm_id":$i,"category":"amenity","type":"hospital","name":"Ospedale $i"}"""
        }
        val requests = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor(
            Interceptor { chain ->
                requests.incrementAndGet()
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fake")
                    .body(answer.toResponseBody()).build()
            },
        ).build()
        val repository = GeocodingRepository(
            client = client,
            tilePois = TilePoiSource(fetchTile = { _, x, y -> if (x == cx && y == cy) hospitalTile else null }),
            typedBackupDelayMillis = 0L,
        )
        val hospital = NearbyCategories.forQuery("pronto soccorso")!!
        suspend fun search(extend: Boolean) = repository.searchNearby(
            query = hospital.searchQuery, osmTag = hospital.osmTag, near = center, category = hospital, extendSparse = extend,
        ).map { it.title }

        assertEquals(listOf("Ospedale Vicino"), search(extend = false))
        assertEquals(0, requests.get())
        assertEquals(listOf("Ospedale Vicino") + (1..5).map { "Ospedale $it" }, search(extend = true))
        assertEquals(1, requests.get())
    }

    @Test
    fun `places without a specific label never show the raw osm value`() = with(TilePoiSource) {
        fun label(subclass: String, className: String) =
            TilePoi("N1", null, className, subclass, center).toSuggestion(center).title
        assertEquals("Biblioteca", label("library", "library"))
        assertEquals("Municipio", label("townhall", "town_hall"))
        assertEquals("Drogheria", label("chemist", "shop"))
        assertEquals("Negozio", label("bag", "shop"))
        assertEquals("Luogo", label("something_new", "unknown"))
        assertEquals(emptyList<String>(), TilePoiSource.placeLabels.filter { it !in EnglishTexts.map })
    }

    @Test
    fun `name matcher scores exact prefix and typo matches`() {
        assertEquals(1.0, PoiNameMatcher.score("grom", "Grom"), 0.0)
        assertTrue(PoiNameMatcher.score("mc donalds", "McDonald's") >= 0.9)
        assertTrue(PoiNameMatcher.score("fradiavlo", "Fradiavolo") >= TilePoiSource.MIN_NAME_SCORE)
        assertTrue(PoiNameMatcher.score("trento", "Bar Trento") >= 0.9)
        assertEquals(0.0, PoiNameMatcher.score("farmacia", "Bar Trento"), 0.0)
    }

    @Test
    fun `category matching separates exact keywords typos and autocomplete`() {
        assertTrue(NearbyCategories.match("ristorante")!!.exact)
        val typo = NearbyCategories.match("ristornte")!!
        assertFalse(typo.exact)
        assertEquals("ristorante", typo.alias)
        assertTrue(NearbyCategories.suggestionsFor("ris").contains("Ristorante"))
        assertTrue(NearbyCategories.suggestionsFor("ristorante").isEmpty())
        assertNotNull(NearbyCategories.forQuery("sushi vicino a me"))
    }

    private fun place(id: String, title: String, lat: Double = 45.07, lon: Double = 7.68) =
        PlaceSuggestion(id = id, title = title, subtitle = "", location = GeoPoint(lat, lon))

    @Test
    fun `place names beat look-alike keywords and misspelt keywords show the category`() {
        val trentoCity = place("R1", "Trento", 46.07, 11.12)
        val station = place("N9", "Porta Nuova")
        val barTrento = TilePoiSource.ScoredSuggestion(place("N5", "Bar Trento"), 0.9)
        val merged = DriveViewModel.mergeTextSearchResults("trento", listOf(barTrento), listOf(trentoCity), listOf(station))
        assertEquals(listOf("Trento", "Bar Trento", "Porta Nuova"), merged.map { it.title })

        val restaurants = listOf(place("N1", "Opificio"), place("N2", "Nonna Bao"))
        val typo = DriveViewModel.mergeTextSearchResults("ristornte", emptyList(), listOf(place("W7", "Via Ristori")), restaurants)
        assertEquals(listOf("Opificio", "Nonna Bao", "Via Ristori"), typo.map { it.title })
    }

    @Test
    fun `nominatim text search puts towns first then nearby places`() {
        fun parsed(id: String, title: String, rank: Int, km: Double) = NominatimParser.Parsed(
            suggestion = place(id, title).copy(distanceMeters = km * 1_000),
            osmTag = "x:y",
            placeRank = rank,
        )
        val local = listOf(parsed("N2", "Trento", 30, 8.1), parsed("N1", "Trento", 30, 8.0))
        val wide = listOf(parsed("R1", "Trento", 16, 250.0), parsed("N1", "Trento", 30, 8.0))
        assertEquals(listOf("R1", "N1", "N2"), NominatimClient.mergeTextResults(local, wide, 6).map { it.id })
    }

    @Test
    fun `merge drops the same place found locally and online`() {
        val local = TilePoiSource.ScoredSuggestion(place("N1", "Grom"), 1.0)
        val merged = DriveViewModel.mergeTextSearchResults("grom", listOf(local), listOf(place("N1", "Grom")), null)
        assertEquals(1, merged.size)
    }
}
