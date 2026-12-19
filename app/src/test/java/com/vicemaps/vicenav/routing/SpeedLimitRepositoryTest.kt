package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.routing.model.SpeedLimitSegment
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedLimitRepositoryTest {
    private val repository = SpeedLimitRepository(client = OkHttpClient())

    @Test
    fun `request json downsamples shape to at most 100 points and asks for speed_limit`() {
        val manyPoints = List(250) { i -> GeoPoint(45.46 + i * 0.0001, 9.19) }
        val payload = repository.buildTraceRequestJson(manyPoints)
        assertTrue(payload.contains("\"costing\":\"auto\""))
        assertTrue(payload.contains("\"shape_match\":\"map_snap\""))
        assertTrue(payload.contains("\"edge.speed_limit\""))
        assertTrue(payload.contains("\"shape\""))
        val count = Regex("\"lat\":").findAll(payload).count()
        assertTrue("Expected <= 100 sampled points, got $count", count in 2..100)
        assertTrue(payload.contains("45.4849"))
    }

    @Test
    fun `parseTraceResponse merges contiguous limits and ignores edges without speed_limit`() {
        // Polyline6 of (25.774600,-80.140780) (25.776400,-80.140000) (25.776400,-80.137000).
        val shape = "o_ddp@v}kzwCooBwo@?ozD"
        val body = """
            {
              "shape": "$shape",
              "edges": [
                {"speed_limit": 50, "begin_shape_index": 0, "end_shape_index": 1},
                {"speed": 30, "begin_shape_index": 1, "end_shape_index": 2}
              ]
            }
        """.trimIndent()
        val segments = repository.parseTraceResponse(body)
        assertEquals(1, segments.size)
        assertEquals(50, segments[0].limitKmh)
        assertEquals(50, SpeedLimitRepository.limitAt(segments, segments[0].fromAlongMeters + 10.0))
        assertNull(SpeedLimitRepository.limitAt(segments, segments[0].toAlongMeters + 50.0))
    }

    @Test
    fun `limitAt handles empty segments`() {
        assertNull(SpeedLimitRepository.limitAt(emptyList<SpeedLimitSegment>(), 100.0))
    }
}
