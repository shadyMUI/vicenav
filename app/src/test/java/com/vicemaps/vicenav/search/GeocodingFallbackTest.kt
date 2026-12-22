package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.core.model.GeoPoint
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/** Photon / Nominatim fallback rules, with every request answered by a fake interceptor. */
class GeocodingFallbackTest {
    private val near = GeoPoint(45.0703, 7.5180)
    private val requests = CopyOnWriteArrayList<HttpUrl>()
    private val nominatimRequests get() = requests.filter { it.host.startsWith("nominatim") }

    @Before
    @After
    fun closeBreakers() {
        GeocodingRepository.photonBreaker.reset()
        NominatimClient.blockedPause.reset()
    }

    /** [answer] returns the HTTP code and body for a URL, or throws like a broken connection. */
    private fun client(answer: (HttpUrl) -> Pair<Int, String>): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(
            Interceptor { chain ->
                val url = chain.request().url
                requests.add(url)
                val (code, body) = answer(url)
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("fake")
                    .body(body.toResponseBody())
                    .build()
            },
        )
        .build()

    private fun repository(client: OkHttpClient, tiles: TilePoiSource? = null) =
        GeocodingRepository(client = client, tilePois = tiles, typedBackupDelayMillis = 0L)

    private fun isPhoton(url: HttpUrl) = url.host.startsWith("photon")

    @Test
    fun `offline phone does not open the breaker but a photon outage does`() = runBlocking {
        val offline = repository(client { throw IOException("no network") })
        assertTrue(runCatching { offline.reverse(near) }.isFailure)
        assertFalse(offline.isUsingBackup)

        val photonDown = repository(client { if (isPhoton(it)) throw IOException("refused") else 200 to REVERSE })
        assertEquals("Bar Centrale", photonDown.reverse(near)?.title)
        assertTrue(photonDown.isUsingBackup)
    }

    @Test
    fun `a rejected query does not open the breaker`() = runBlocking {
        val repository = repository(client { if (isPhoton(it)) 400 to "" else 200 to REVERSE })
        assertEquals("Bar Centrale", repository.reverse(near)?.title)
        assertFalse(repository.isUsingBackup)
    }

    @Test
    fun `short text with no photon result does not reach nominatim`() = runBlocking {
        val repository = repository(client { if (isPhoton(it)) 200 to NO_FEATURES else 200 to "[]" })
        assertTrue(repository.search("gar", near).isEmpty())
        assertEquals(0, nominatimRequests.size)
    }

    @Test
    fun `nominatim answers are reused after a small gps movement`() = runBlocking {
        val repository = repository(client { if (isPhoton(it)) 200 to NO_FEATURES else 200 to "[$REVERSE]" })
        val first = repository.search("bar centrale", near).single()
        val sent = nominatimRequests.size
        val moved = GeoPoint(near.lat + 0.0005, near.lon)
        val second = repository.search("bar centrale", moved).single()
        assertEquals(sent, nominatimRequests.size)
        assertEquals(near.distanceTo(first.location), first.distanceMeters!!, 0.01)
        assertEquals(moved.distanceTo(second.location), second.distanceMeters!!, 0.01)
    }

    @Test
    fun `nominatim is left alone after a refusal`() = runBlocking {
        val client = client { 429 to "" }
        val nominatim = NominatimClient(client)
        assertTrue(runCatching { nominatim.reverse(near) }.isFailure)
        assertTrue(runCatching { nominatim.reverse(near) }.isFailure)
        assertEquals(1, requests.size)
    }

    @Test
    fun `sparse tile results are extended online keeping every tile place`() {
        fun place(id: String, title: String, lat: Double, distance: Double) =
            PlaceSuggestion(id, title, "", GeoPoint(lat, 7.5), distance)
        val tiles = listOf(place("N1", "Distributore", 45.0, 900.0), place("N2", "Distributore", 45.0002, 920.0))
        val online = listOf(
            place("N1", "Distributore", 45.0, 900.0),
            place("W8", "Distributore", 45.0001, 910.0), // the same station drawn as an area
            place("N3", "Eni", 45.1, 9_000.0),
        )
        assertEquals(listOf("N1", "N2", "N3"), GeocodingRepository.mergeTileResults(tiles, online, 10).map { it.id })
        assertTrue(GeocodingRepository.SPARSE_RADII_METERS.first() >= 8_000.0)
    }

    @Test
    fun `breaker measures elapsed time from any clock origin`() {
        var now = -5_000_000_000L
        val breaker = ServiceBreaker(pauseMillis = 1_000L, nowNanos = { now })
        assertFalse(breaker.isOpen)
        breaker.open()
        assertTrue(breaker.isOpen)
        now += 1_000_000_000L
        assertFalse(breaker.isOpen)
    }

    private companion object {
        const val NO_FEATURES = """{"type":"FeatureCollection","features":[]}"""
        const val REVERSE = """{"lat":"45.0704","lon":"7.5181","osm_type":"node","osm_id":5,"category":"amenity","type":"bar","name":"Bar Centrale","address":{"road":"Via Roma","city":"Rivoli"}}"""
    }
}
