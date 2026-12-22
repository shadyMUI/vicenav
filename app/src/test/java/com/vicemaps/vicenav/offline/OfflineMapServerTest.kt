package com.vicemaps.vicenav.offline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfflineMapServerTest {
    @Test
    fun `tile path matches the path the map requests`() {
        val expected = "/planet/20261214_190122_pt/{z}/{x}/{y}.pbf"
        assertEquals(
            expected,
            OfflineMapServer.tilePathFromUrl("https://tiles.openfreemap.org/planet/20261214_190122_pt/{z}/{x}/{y}.pbf"),
        )
        assertEquals(expected, OfflineMapServer.tilePathFromUrl("20261214_190122_pt/{z}/{x}/{y}.pbf"))
        assertEquals(expected, OfflineMapServer.tilePathFromUrl("http://127.0.0.1:4321/planet/20261214_190122_pt/{z}/{x}/{y}.pbf"))
        assertEquals("planet/20261214_190122_pt/14/1/2.pbf", OfflineMapServer.cacheRelativePath("/planet/20261214_190122_pt/14/1/2.pbf"))
    }

    @Test
    fun `only missing resources are final, everything else can be retried`() {
        assertEquals(FetchResult.CACHED, OfflineMapServer.classifyResponse(200, 1_000))
        assertEquals(FetchResult.ABSENT, OfflineMapServer.classifyResponse(200, 0))
        assertEquals(FetchResult.ABSENT, OfflineMapServer.classifyResponse(204, 0))
        assertEquals(FetchResult.ABSENT, OfflineMapServer.classifyResponse(404, 0))
        assertEquals(FetchResult.FAILED, OfflineMapServer.classifyResponse(429, 0))
        assertEquals(FetchResult.FAILED, OfflineMapServer.classifyResponse(503, 0))
        assertEquals(FetchResult.FAILED, OfflineMapServer.classifyResponse(403, 0))
    }

    @Test
    fun `tile template is read from the TileJSON and broken documents are refused`() {
        assertEquals(
            "/planet/v1/{z}/{x}/{y}.pbf",
            OfflineMapServer.templateFromTileJson("""{"tiles":["https://tiles.openfreemap.org/planet/v1/{z}/{x}/{y}.pbf"],"maxzoom":14}"""),
        )
        assertNull(OfflineMapServer.templateFromTileJson("""{"tiles":["https://tiles.openfree"""))
        assertNull(OfflineMapServer.templateFromTileJson("{}"))
    }

    @Test
    fun `request lines are read up to a limit`() {
        val input = "GET /planet HTTP/1.1\r\nHost: x\r\n\r\n".byteInputStream()
        assertEquals("GET /planet HTTP/1.1", OfflineMapServer.readLine(input))
        assertEquals("Host: x", OfflineMapServer.readLine(input))
        assertEquals("", OfflineMapServer.readLine(input))
        assertNull(OfflineMapServer.readLine(input))
        assertNull(OfflineMapServer.readLine("a".repeat(100_000).byteInputStream()))
    }
}
