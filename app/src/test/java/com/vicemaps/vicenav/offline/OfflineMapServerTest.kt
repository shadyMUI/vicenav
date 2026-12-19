package com.vicemaps.vicenav.offline

import org.junit.Assert.assertEquals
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
}
