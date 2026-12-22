package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.core.model.GeoPoint
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OsmDetailsRepositoryTest {
    private val repository = OsmDetailsRepository(client = OkHttpClient())
    private val geocoder = GeocodingRepository(client = OkHttpClient())

    @Test
    fun `reverse url requests photon reverse at the poi coordinates`() {
        val url = geocoder.buildReverseUrl(GeoPoint(25.774602, -80.140762))
        assertEquals("photon.komoot.io", url.host)
        assertEquals("/reverse", url.encodedPath)
        assertEquals("25.774602", url.queryParameter("lat"))
        assertEquals("-80.140762", url.queryParameter("lon"))
    }

    @Test
    fun `search url biases photon by name around the poi coordinates`() {
        val url = geocoder.buildUrl("Publix", GeoPoint(25.7906, -80.1300), limit = 5)
        assertEquals("photon.komoot.io", url.host)
        assertEquals("/api/", url.encodedPath)
        assertEquals("Publix", url.queryParameter("q"))
        assertEquals("25.79060", url.queryParameter("lat"))
        assertEquals("-80.13000", url.queryParameter("lon"))
        assertEquals("5", url.queryParameter("limit"))
    }

    @Test
    fun `element url points at the osm api json endpoint`() {
        val url = repository.buildElementUrl("node", 240109189L)
        assertEquals("api.openstreetmap.org", url.host)
        assertEquals("/api/0.6/node/240109189.json", url.encodedPath)
    }

    @Test
    fun `empty details are detected`() {
        assertTrue(PoiDetails().isEmpty)
        assertTrue(PoiDetails(phone = "  ", website = null, openingHours = null).isEmpty)
        assertFalse(PoiDetails(phone = "+39 055 1234567").isEmpty)
        assertFalse(PoiDetails(website = "https://example.org").isEmpty)
        assertFalse(PoiDetails(openingHours = "Mo-Su 09:00-20:00").isEmpty)
    }

    @Test
    fun `a neighbour with another name is not matched`() {
        val here = GeoPoint(45.0700, 7.5180)
        fun place(id: String, title: String, lat: Double) = PlaceSuggestion(id, title, "", GeoPoint(lat, 7.5180))
        val neighbour = place("N1", "Ferramenta Rossi", 45.0701)
        val venue = place("N2", "Bar Centrale", 45.0703)
        val farBranch = place("N3", "Bar Centrale", 45.0800)
        assertEquals("N2", repository.pickMatch(listOf(neighbour, venue, farBranch), here, "Bar Centrale")?.id)
        assertNull(repository.pickMatch(listOf(neighbour, farBranch), here, "Bar Centrale"))
    }
}
