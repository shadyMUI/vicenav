package com.vicemaps.vicenav.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapScaleTest {
    @Test
    fun `resolution is based on 512 dp tiles`() {
        // The whole equator (40 075 km) is 512 dp wide at zoom 0.
        assertEquals(40_075_016.7, MapScale.metersPerDp(0.0, 0.0) * 512, 1.0)
        assertEquals(MapScale.metersPerDp(45.0, 10.0) / 2, MapScale.metersPerDp(45.0, 11.0), 1e-9)
    }

    @Test
    fun `zoom for a radius draws it at the requested size`() {
        val zoom = MapScale.zoomFor(lat = 45.0, meters = 3_000.0, dp = 150.0)

        assertEquals(150.0, 3_000.0 / MapScale.metersPerDp(45.0, zoom), 1e-6)
    }

    @Test
    fun `scale bar width matches its label at every zoom`() {
        for (step in 0..200) {
            val zoom = step / 10.0
            val bar = MapScale.scaleBarFor(45.0, zoom)!!
            val (value, unit) = bar.label.split(" ")
            val meters = value.toDouble() * if (unit == "km") 1_000 else 1
            assertEquals(meters / MapScale.metersPerDp(45.0, zoom), bar.widthDp.toDouble(), 0.01)
            assertTrue("zoom $zoom: ${bar.widthDp}", bar.widthDp in 40f..120f)
        }
    }
}
