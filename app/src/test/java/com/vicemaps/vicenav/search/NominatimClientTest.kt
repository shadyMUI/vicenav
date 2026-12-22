package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.core.model.GeoPoint
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NominatimClientTest {
    private val client = NominatimClient(client = OkHttpClient())

    @Test
    fun `search url asks for italian jsonv2 results with optional bounded viewbox`() {
        val url = client.buildSearchUrl(
            query = "ristorante",
            near = GeoPoint(45.0703, 7.6869),
            radiusMeters = 2_000.0,
            bounded = true,
            limit = 10,
        )
        assertEquals("nominatim.openstreetmap.org", url.host)
        assertEquals("/search", url.encodedPath)
        assertEquals("jsonv2", url.queryParameter("format"))
        assertEquals("it", url.queryParameter("accept-language"))
        assertEquals("1", url.queryParameter("bounded"))
        assertEquals("10", url.queryParameter("limit"))
        assertTrue(!url.queryParameter("viewbox").isNullOrBlank())
    }

    @Test
    fun `parses nominatim places with photon style osm ids and distance`() {
        val body = """
            [
              {
                "lat": "45.0710",
                "lon": "7.6870",
                "osm_type": "node",
                "osm_id": 123456,
                "category": "amenity",
                "type": "restaurant",
                "name": "Trattoria Test",
                "address": {"road": "Via Roma", "house_number": "10", "city": "Torino", "country": "Italia"}
              },
              {
                "lat": "45.0720",
                "lon": "7.6880",
                "osm_type": "way",
                "osm_id": 789,
                "category": "highway",
                "type": "residential",
                "address": {"road": "Via Po", "city": "Torino", "country": "Italia"}
              }
            ]
        """.trimIndent()
        val parsed = NominatimParser.parse(body, near = GeoPoint(45.0703, 7.6869))
        assertEquals(2, parsed.size)
        assertEquals("N123456", parsed[0].suggestion.id)
        assertEquals("Trattoria Test", parsed[0].suggestion.title)
        assertEquals("Via Roma 10, Torino, Italia", parsed[0].suggestion.subtitle)
        assertEquals("amenity:restaurant", parsed[0].osmTag)
        assertTrue((parsed[0].suggestion.distanceMeters ?: 0.0) > 0.0)

        val filtered = NominatimClient.filterByTag(parsed, "amenity:restaurant")
        assertEquals(1, filtered.size)
        assertEquals("N123456", filtered.single().suggestion.id)
    }

    @Test
    fun `filterByTag returns empty instead of falling back to non-matching streets`() {
        val body = """
            [
              {
                "lat": "25.7869",
                "lon": "-80.1322",
                "osm_type": "way",
                "osm_id": 100,
                "category": "highway",
                "type": "pedestrian",
                "address": {"road": "Española Way", "house_number": "445", "city": "Miami Beach"}
              }
            ]
        """.trimIndent()
        val parsed = NominatimParser.parse(body, near = GeoPoint(25.7810, -80.1350))
        assertEquals(1, parsed.size)
        assertFalse(parsed.single().hasExplicitName)
        assertTrue(NominatimClient.filterByTag(parsed, "amenity:restaurant").isEmpty())
    }

    @Test
    fun `parse marks explicit name presence for unnamed amenity nodes`() {
        val body = """
            [
              {
                "lat": "25.7869",
                "lon": "-80.1322",
                "osm_type": "node",
                "osm_id": 200,
                "category": "amenity",
                "type": "restaurant",
                "address": {"road": "Española Way", "house_number": "445", "city": "Miami Beach"}
              },
              {
                "lat": "25.7870",
                "lon": "-80.1325",
                "osm_type": "node",
                "osm_id": 201,
                "category": "amenity",
                "type": "restaurant",
                "name": "La Leggenda",
                "address": {"road": "Española Way", "house_number": "224", "city": "Miami Beach"}
              }
            ]
        """.trimIndent()
        val parsed = NominatimParser.parse(body, near = GeoPoint(25.7810, -80.1350))
        assertEquals(2, parsed.size)
        assertFalse(parsed[0].hasExplicitName)
        assertTrue(parsed[1].hasExplicitName)
    }

    @Test
    fun `tagQueryFor converts osm tags into nominatim bracket syntax`() {
        assertEquals("[amenity=restaurant]", NominatimClient.tagQueryFor("amenity:restaurant"))
        assertEquals("[leisure=fitness_centre]", NominatimClient.tagQueryFor("leisure:fitness_centre"))
        assertNull(NominatimClient.tagQueryFor(null))
        assertNull(NominatimClient.tagQueryFor("invalid"))
    }

    @Test
    fun `parse gives Italian fallback labels to unnamed parking, atm and fuel`() {
        val body = """
            [
              {
                "lat": "45.0705",
                "lon": "7.5182",
                "osm_type": "way",
                "osm_id": 301,
                "category": "amenity",
                "type": "parking",
                "address": {"road": "Via Roma", "city": "Rivoli"}
              },
              {
                "lat": "45.0706",
                "lon": "7.5185",
                "osm_type": "node",
                "osm_id": 302,
                "category": "amenity",
                "type": "atm",
                "address": {"road": "Corso Susa", "city": "Rivoli"}
              },
              {
                "lat": "45.0708",
                "lon": "7.5188",
                "osm_type": "node",
                "osm_id": 303,
                "category": "amenity",
                "type": "fuel",
                "address": {"road": "Corso Francia", "city": "Rivoli"}
              }
            ]
        """.trimIndent()
        val parsed = NominatimParser.parse(body, near = GeoPoint(45.0700, 7.5180))
        assertEquals(3, parsed.size)
        assertEquals("Parcheggio", parsed[0].suggestion.title)
        assertEquals("Via Roma, Rivoli", parsed[0].suggestion.subtitle)
        assertFalse(parsed[0].hasExplicitName)
        assertEquals("Bancomat", parsed[1].suggestion.title)
        assertEquals("Corso Susa, Rivoli", parsed[1].suggestion.subtitle)
        assertFalse(parsed[1].hasExplicitName)
        assertEquals("Distributore", parsed[2].suggestion.title)
        assertEquals("Corso Francia, Rivoli", parsed[2].suggestion.subtitle)
        assertFalse(parsed[2].hasExplicitName)
    }

    @Test
    fun `mergeCategoryResults preserves closest venues across expanding radii and deduplicates`() {
        val close = PlaceSuggestion("N1", "Trattoria A", "Via Roma, Rivoli", GeoPoint(45.07, 7.51), 150.0)
        val duplicateClose = PlaceSuggestion("N1", "Trattoria A", "Via Roma, Rivoli", GeoPoint(45.07, 7.51), 150.0)
        val duplicateLabel = PlaceSuggestion("N9", "trattoria a", "via roma, rivoli", GeoPoint(45.07, 7.51), 160.0)
        val mid = PlaceSuggestion("N2", "Osteria B", "Corso Susa, Rivoli", GeoPoint(45.075, 7.52), 600.0)
        val far = PlaceSuggestion("N3", "Ristorante C", "Torino", GeoPoint(45.08, 7.65), 10_000.0)

        val merged = NominatimClient.mergeCategoryResults(
            batches = listOf(listOf(close), listOf(duplicateClose, duplicateLabel, mid, far)),
            limit = 2,
        )
        assertEquals(listOf("N1", "N2"), merged.map { it.id })
    }

    @Test
    fun `parse gives italian fallback title to unnamed restaurant`() {
        val body = """
            [
              {
                "lat": "45.0705",
                "lon": "7.5182",
                "osm_type": "node",
                "osm_id": 401,
                "category": "amenity",
                "type": "restaurant",
                "address": {"road": "Via Piol", "house_number": "10", "city": "Rivoli"}
              }
            ]
        """.trimIndent()
        val parsed = NominatimParser.parse(body, near = GeoPoint(45.07, 7.518)).single()
        assertEquals("Ristorante", parsed.suggestion.title)
        assertEquals("Via Piol 10, Rivoli", parsed.suggestion.subtitle)
        assertFalse(parsed.hasExplicitName)
    }

    @Test
    fun `single category sweep starts with a tight box and grows monotonically`() {
        val radii = NominatimClient.CATEGORY_RADII_METERS
        assertTrue("first box must be tight", radii.first() <= 300.0)
        assertTrue("boxes must grow", radii.zipWithNext().all { (a, b) -> b > a })
        assertTrue("last box reaches the suburbs", radii.last() >= 8_000.0)
    }

    @Test
    fun `parseReverse returns null for error payloads`() {
        assertNull(NominatimParser.parseReverse("""{"error":"Unable to geocode"}"""))
    }

    @Test
    fun `unnamed places on one street stay separate and split streets are merged`() {
        fun place(id: Int, category: String, type: String, lat: Double) =
            """{"lat":"$lat","lon":"7.5182","osm_type":"way","osm_id":$id,"category":"$category","type":"$type","address":{"road":"Via Roma","city":"Rivoli"}}"""
        val body = listOf(
            place(1, "amenity", "parking", 45.0750),
            place(2, "amenity", "parking", 45.0705),
            place(3, "highway", "residential", 45.0710),
            place(4, "highway", "residential", 45.0740),
        ).joinToString(",", "[", "]")
        val parsed = NominatimParser.parse(body, near = GeoPoint(45.07, 7.5182))
        assertEquals(listOf("W1", "W2", "W3"), parsed.map { it.suggestion.id })

        val parking = parsed.filter { it.osmTag == "amenity:parking" }.map { it.suggestion }
        assertEquals(listOf("W2", "W1"), NominatimClient.mergeCategoryResults(listOf(parking), limit = 10).map { it.id })
    }

    @Test
    fun `throttle wait is bounded whatever the clock says`() {
        val second = 1_000_000_000L
        assertEquals(0L, NominatimClient.throttleWaitMillis(null, -5 * second))
        assertEquals(1_100L, NominatimClient.throttleWaitMillis(-5 * second, -5 * second))
        assertEquals(100L, NominatimClient.throttleWaitMillis(0L, second))
        assertEquals(0L, NominatimClient.throttleWaitMillis(0L, 10 * second))
        assertEquals(1_100L, NominatimClient.throttleWaitMillis(3_600 * second, 0L))
    }

    @Test
    fun `settlements are flagged`() {
        val body = """
            [
              {"lat":"45.07","lon":"7.51","osm_type":"relation","osm_id":1,"category":"boundary","type":"administrative","name":"Rivoli","place_rank":16},
              {"lat":"45.07","lon":"7.52","osm_type":"node","osm_id":2,"category":"railway","type":"stop","name":"Rivoli","place_rank":30}
            ]
        """.trimIndent()
        val byId = NominatimParser.parse(body).associate { it.suggestion.id to it.suggestion.isSettlement }
        assertEquals(true, byId["R1"])
        // Same label as the town: streets, stops and areas are merged by label.
        assertFalse("N2" in byId)
    }
}
