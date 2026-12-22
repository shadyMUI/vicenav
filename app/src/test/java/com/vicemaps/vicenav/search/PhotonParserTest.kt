package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.core.model.GeoPoint
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotonParserTest {

    // Trimmed real answer of photon.komoot.io for "ocean drive" near South Beach.
    private val oceanDrive = """
        {"type":"FeatureCollection","features":[
          {"type":"Feature","properties":{"osm_type":"W","osm_id":534809511,"osm_key":"highway",
            "osm_value":"tertiary","type":"street","name":"Ocean Drive","locality":"Española Way",
            "city":"Miami Beach","county":"Miami-Dade","state":"Florida","country":"United States",
            "postcode":"33139","countrycode":"US","extent":[-80.1306469,25.7826751,-80.1301429,25.7803806]},
           "geometry":{"type":"Point","coordinates":[-80.1303947,25.7815278]}},
          {"type":"Feature","properties":{"osm_type":"N","osm_id":42,"type":"house",
            "street":"Collins Avenue","housenumber":"1601","city":"Miami Beach","state":"Florida",
            "country":"United States"},
           "geometry":{"type":"Point","coordinates":[-80.1298,25.7889]}},
          {"type":"Feature","properties":{"osm_type":"N","osm_id":43,"name":"No geometry"}},
          {"type":"Feature","properties":{"osm_type":"N","osm_id":44,"name":"Lummus Park",
            "street":"Ocean Drive","city":"Miami Beach","state":"Florida"},
           "geometry":{"type":"Point","coordinates":[-80.1295,25.7790]}}
        ]}
    """.trimIndent()

    @Test
    fun `parses named street with city and state`() {
        val results = PhotonParser.parse(oceanDrive)

        val first = results.first()
        assertEquals("Ocean Drive", first.title)
        assertEquals("Miami Beach, Florida", first.subtitle)
        assertEquals(25.7815278, first.location.lat, 1e-9)
        assertEquals(-80.1303947, first.location.lon, 1e-9)
        assertNull(first.distanceMeters)
    }

    @Test
    fun `address without name uses street and house number as title`() {
        val address = PhotonParser.parse(oceanDrive)[1]

        assertEquals("Collins Avenue 1601", address.title)
        assertEquals("Miami Beach, Florida", address.subtitle)
    }

    @Test
    fun `named place keeps its street in the subtitle`() {
        val park = PhotonParser.parse(oceanDrive).last()

        assertEquals("Lummus Park", park.title)
        assertEquals("Ocean Drive, Miami Beach, Florida", park.subtitle)
    }

    @Test
    fun `features without coordinates are skipped`() {
        val titles = PhotonParser.parse(oceanDrive).map { it.title }

        assertEquals(3, titles.size)
        assertFalse("No geometry" in titles)
    }

    @Test
    fun `distance from the bias point is computed`() {
        val near = GeoPoint(25.7810, -80.1349)
        val first = PhotonParser.parse(oceanDrive, near).first()

        assertNotNull(first.distanceMeters)
        val distance = first.distanceMeters!!
        // About 460 m east of the bias point.
        assertTrue("distance was $distance", distance in 400.0..520.0)
    }

    @Test
    fun `empty collection gives no suggestions`() {
        assertTrue(PhotonParser.parse("""{"type":"FeatureCollection","features":[]}""").isEmpty())
    }

    @Test
    fun `request url has bias and limit but no lang parameter`() {
        val url = GeocodingRepository(client = OkHttpClient()).buildUrl("ocean drive", GeoPoint(25.781, -80.1349), 5)

        assertEquals("photon.komoot.io", url.host)
        assertEquals("ocean drive", url.queryParameter("q"))
        assertEquals("25.78100", url.queryParameter("lat"))
        assertEquals("-80.13490", url.queryParameter("lon"))
        assertEquals("5", url.queryParameter("limit"))
        assertNull(url.queryParameter("lang"))
    }

    @Test
    fun `towns are flagged as settlements and stops are not`() {
        val body = """
            {"type":"FeatureCollection","features":[
              {"properties":{"osm_type":"R","osm_id":1,"osm_key":"place","osm_value":"city","type":"city","name":"Trento"},
               "geometry":{"coordinates":[11.12,46.07]}},
              {"properties":{"osm_type":"N","osm_id":2,"osm_key":"highway","osm_value":"bus_stop","type":"house","name":"Trento","city":"Rivoli"},
               "geometry":{"coordinates":[7.51,45.07]}}
            ]}
        """.trimIndent()
        assertEquals(listOf(true, false), PhotonParser.parse(body).map { it.isSettlement })
    }
}
