package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.i18n.AppLanguage
import com.vicemaps.vicenav.i18n.EnglishTexts
import com.vicemaps.vicenav.i18n.L10n
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NearbyCategoriesTest {

    private fun suggestion(lat: Double, lon: Double, distance: Double?) = PlaceSuggestion(
        id = "$lat,$lon",
        title = "Place",
        subtitle = "",
        location = GeoPoint(lat, lon),
        distanceMeters = distance,
    )

    @Test
    fun `generic italian and english terms map to nearby categories`() {
        val restaurant = NearbyCategories.forQuery("Ristorante")!!
        assertEquals("restaurant", restaurant.searchQuery)
        assertEquals("amenity:restaurant", restaurant.osmTag)
        assertEquals("poi_restaurant", NearbyCategories.forQuery("ristoranti")?.iconId)
        assertEquals("cafe", NearbyCategories.forQuery("  Caffè ")?.searchQuery)
        assertEquals("amenity:cafe", NearbyCategories.forQuery("  Caffè ")?.osmTag)
        assertEquals("amenity:bar", NearbyCategories.forQuery("Bar")?.osmTag)
        assertEquals("amenity:fuel", NearbyCategories.forQuery("Benzinaio")?.osmTag)
        assertEquals("amenity:pharmacy", NearbyCategories.forQuery("farmacia")?.osmTag)
        assertEquals("pizzeria", NearbyCategories.forQuery("Pizzeria")?.searchQuery)
        assertEquals("amenity:restaurant", NearbyCategories.forQuery("Pizzeria")?.osmTag)
    }

    @Test
    fun `photon url carries the osm tag filter only when requested`() {
        val repository = GeocodingRepository(client = OkHttpClient())
        val tagged = repository.buildUrl("restaurant", GeoPoint(25.79, -80.13), 6, "amenity:restaurant")
        assertEquals("amenity:restaurant", tagged.queryParameter("osm_tag"))
        assertNull(tagged.queryParameter("bbox"))
        val plain = repository.buildUrl("ocean drive", GeoPoint(25.79, -80.13), 6)
        assertNull(plain.queryParameter("osm_tag"))
    }

    @Test
    fun `nearby search adds a bounding box around the user`() {
        val repository = GeocodingRepository(client = OkHttpClient())
        val near = GeoPoint(25.79, -80.13)
        val url = repository.buildUrl(
            "restaurant",
            near,
            6,
            "amenity:restaurant",
            GeocodingRepository.NEARBY_RADIUS_METERS,
        )

        val bbox = url.queryParameter("bbox")!!.split(",").map { it.toDouble() }
        assertEquals(4, bbox.size)
        assertTrue("minLon", bbox[0] < near.lon)
        assertTrue("minLat", bbox[1] < near.lat)
        assertTrue("maxLon", bbox[2] > near.lon)
        assertTrue("maxLat", bbox[3] > near.lat)
        // About +/-30 km around Miami Beach (±0.27 deg latitude, wider in longitude).
        assertEquals(0.27, near.lat - bbox[1], 0.02)
        assertTrue("lon span wider than lat", near.lon - bbox[0] > near.lat - bbox[1])
    }

    @Test
    fun `proximity phrases resolve to the base category`() {
        assertEquals("amenity:restaurant", NearbyCategories.forQuery("ristorante vicino")?.osmTag)
        assertEquals("amenity:fuel", NearbyCategories.forQuery("benzinaio nei dintorni")?.osmTag)
        assertEquals("amenity:bar", NearbyCategories.forQuery("bar vicino a me")?.osmTag)
        assertEquals("amenity:pharmacy", NearbyCategories.forQuery("farmacia qui vicino")?.osmTag)
        assertEquals("amenity:restaurant", NearbyCategories.forQuery("dove mangiare")?.osmTag)
    }

    @Test
    fun `everyday italian categories map to proper tags and query modes`() {
        assertEquals("tourism:hotel", NearbyCategories.forQuery("hotel")?.osmTag)
        assertEquals("tourism:hotel", NearbyCategories.forQuery("albergo")?.osmTag)
        assertEquals("amenity:ice_cream", NearbyCategories.forQuery("gelateria")?.osmTag)
        assertEquals("shop:bakery", NearbyCategories.forQuery("panetteria")?.osmTag)
        assertEquals("shop:tobacco", NearbyCategories.forQuery("tabaccheria")?.osmTag)
        assertEquals("amenity:charging_station", NearbyCategories.forQuery("colonnina")?.osmTag)
        assertEquals("amenity:pub", NearbyCategories.forQuery("pub")?.osmTag)
        assertEquals("shop:hairdresser", NearbyCategories.forQuery("barbiere")?.osmTag)
        assertEquals("amenity:car_wash", NearbyCategories.forQuery("autolavaggio")?.osmTag)

        assertFalse(NearbyCategories.forQuery("pizzeria")!!.useTagQuery)
        assertTrue(NearbyCategories.forQuery("ristorante")!!.useTagQuery)
        assertTrue(NearbyCategories.forQuery("palestra")!!.useTagQuery)
        assertTrue(NearbyCategories.forQuery("benzinaio")!!.useTagQuery)
    }

    @Test
    fun `keyword cibo maps to several nearby categories with restaurant first`() {
        val cibo = NearbyCategories.forQueryAll("cibo")
        val tags = cibo.map { it.osmTag }
        assertTrue("restaurants", "amenity:restaurant" in tags)
        assertTrue("supermarkets", "shop:supermarket" in tags)
        assertTrue("fast food", "amenity:fast_food" in tags)
        assertTrue("bakery", "shop:bakery" in tags)
        assertTrue("ice cream", "amenity:ice_cream" in tags)
        assertEquals("amenity:restaurant", NearbyCategories.forQuery("cibo")?.osmTag)
        assertEquals(cibo, NearbyCategories.forQueryAll("Cibo"))
        assertEquals(cibo, NearbyCategories.forQueryAll("dove mangiare"))
        assertEquals(cibo, NearbyCategories.forQueryAll("mangiare"))
    }

    @Test
    fun `keywords for other groups return multiple categories`() {
        assertTrue(NearbyCategories.forQueryAll("bar").map { it.osmTag }.containsAll(listOf("amenity:bar", "amenity:cafe", "amenity:pub")))
        assertTrue(NearbyCategories.forQueryAll("shopping").size >= 3)
        assertTrue(NearbyCategories.forQueryAll("salute").map { it.osmTag }.containsAll(listOf("amenity:pharmacy", "amenity:hospital")))
        assertTrue(NearbyCategories.forQueryAll("auto").map { it.osmTag }.contains("amenity:fuel"))
        assertEquals(1, NearbyCategories.forQueryAll("farmacia").size)
    }

    @Test
    fun `health and worship categories match only their own tile places`() {
        fun poi(subclass: String, className: String = subclass) = TilePoi("N1", null, className, subclass, GeoPoint(45.0, 7.6))
        fun matches(query: String, poi: TilePoi) = NearbyCategories.forQuery(query)!!.matchesTilePoi(poi)
        assertTrue(matches("farmacia", poi("pharmacy")))
        assertFalse(matches("farmacia", poi("chemist", "shop")))
        assertTrue(matches("parafarmacia", poi("chemist", "shop")))
        assertTrue(matches("pronto soccorso", poi("hospital")))
        assertFalse(matches("pronto soccorso", poi("clinic", "hospital")))
        assertTrue(matches("clinica", poi("clinic", "hospital")))
        assertTrue(matches("moschea", poi("muslim", "place_of_worship")))
        assertFalse(matches("moschea", poi("christian", "place_of_worship")))
        assertFalse(matches("chiesa", poi("muslim", "place_of_worship")))
        assertTrue(matches("chiesa", poi("place_of_worship")))
        assertTrue(matches("luogo di culto", poi("jewish", "place_of_worship")))
    }

    @Test
    fun `suggestions keep accents and cover keywords too short to search`() {
        assertEquals(listOf("Bagni pubblici"), NearbyCategories.suggestionsFor("wc"))
        assertTrue("Caffè" in NearbyCategories.suggestionsFor("caff"))
        assertTrue("Sanità" in NearbyCategories.suggestionsFor("sani"))
        assertTrue(NearbyCategories.suggestionsFor("bar").isEmpty())
    }

    @Test
    fun `every suggestion is searchable and has an English text`() {
        val prefixes = NearbyCategories.keywords.flatMapTo(sortedSetOf()) { word -> (2..4).map { word.take(it) } }
        L10n.apply(AppLanguage.ENGLISH)
        try {
            val labels = prefixes.flatMapTo(sortedSetOf()) { NearbyCategories.suggestionsFor(it) }
            assertTrue(labels.isNotEmpty())
            assertEquals(emptyList<String>(), labels.filter { it !in EnglishTexts.map })
            assertEquals(emptyList<String>(), labels.filter { NearbyCategories.match(it)?.exact != true })
        } finally {
            L10n.apply(AppLanguage.ITALIAN)
        }
    }

    @Test
    fun `typos still resolve to the right category`() {
        assertEquals("amenity:restaurant", NearbyCategories.forQuery("ristornte")?.osmTag)
        assertEquals("amenity:restaurant", NearbyCategories.forQuery("ristorante vicino a me")?.osmTag)
        assertEquals("amenity:restaurant", NearbyCategories.forQuery("ristornte vicino a me")?.osmTag)
        assertEquals("amenity:fuel", NearbyCategories.forQuery("benzinao")?.osmTag)
        assertEquals("amenity:pharmacy", NearbyCategories.forQuery("farmacai")?.osmTag)
        assertEquals("shop:supermarket", NearbyCategories.forQuery("supermercto")?.osmTag)
        assertEquals("amenity:restaurant", NearbyCategories.forQuery("pizzria")?.osmTag)
        assertEquals("amenity:restaurant", NearbyCategories.forQuery("restorant")?.osmTag)
        assertEquals("amenity:restaurant", NearbyCategories.forQuery("un ristorante aperto")?.osmTag)
        assertEquals("amenity:restaurant", NearbyCategories.forQuery("miglior ristorante")?.osmTag)
        assertEquals("amenity:restaurant", NearbyCategories.forQuery("ristoranti")?.osmTag)
        assertTrue(NearbyCategories.forQueryAll("cibi").isNotEmpty())
    }

    @Test
    fun `edit distance handles insertions deletions substitutions and transpositions`() {
        assertEquals(0, NearbyCategories.editDistance("bar", "bar"))
        assertEquals(1, NearbyCategories.editDistance("ristornte", "ristorante"))
        assertEquals(1, NearbyCategories.editDistance("pizzria", "pizzeria"))
        assertEquals(1, NearbyCategories.editDistance("farmacai", "farmacia"))
        assertEquals(2, NearbyCategories.editDistance("restorant", "restaurant"))
    }

    @Test
    fun `short unrelated words are not fuzzy matched`() {
        assertNull(NearbyCategories.forQuery("cane"))
        assertNull(NearbyCategories.forQuery("casa"))
        assertNull(NearbyCategories.forQuery("via"))
    }

    @Test
    fun `specific names are not generic categories`() {
        assertNull(NearbyCategories.forQuery("mc"))
        assertNull(NearbyCategories.forQuery("McDonald's"))
        assertNull(NearbyCategories.forQuery("Ocean Drive"))
        assertNull(NearbyCategories.forQuery(""))
    }

    @Test
    fun `nearby results are sorted by distance and filtered to the radius`() {
        val near = GeoPoint(25.7900, -80.1300)
        val far = GeoPoint(26.5, -80.2) // ~79 km north, outside the nearby radius
        val results = listOf(
            suggestion(far.lat, far.lon, null),
            suggestion(near.lat + 0.01, near.lon, 1100.0),
            suggestion(near.lat, near.lon + 0.005, 500.0),
        )

        val sorted = GeocodingRepository.sortNearby(results, near)

        assertEquals(2, sorted.size)
        assertEquals(500.0, sorted[0].distanceMeters!!, 1e-9)
        assertEquals(1100.0, sorted[1].distanceMeters!!, 1e-9)
    }

    @Test
    fun `nearby filter computes missing distances from the reference point`() {
        val near = GeoPoint(25.7900, -80.1300)
        val results = listOf(suggestion(near.lat, near.lon, null))

        val sorted = GeocodingRepository.sortNearby(results, near)

        assertEquals(1, sorted.size)
        assertEquals(0.0, sorted[0].distanceMeters!!, 1e-6)
    }
}
