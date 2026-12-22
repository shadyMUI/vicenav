package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.map.RouteGeometry
import com.vicemaps.vicenav.routing.model.SpeedLimitSegment
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class SpeedLimitRepositoryTest {
    private val repository = SpeedLimitRepository(client = OkHttpClient())

    @Test
    fun `request json keeps every point of the route and asks for speed_limit`() {
        val manyPoints = List(250) { i -> GeoPoint(45.46 + i * 0.0001, 9.19) }
        val payload = repository.buildTraceRequestJson(manyPoints)
        assertTrue(payload.contains("\"costing\":\"auto\""))
        assertTrue(payload.contains("\"shape_match\":\"map_snap\""))
        assertTrue(payload.contains("\"edge.speed_limit\""))
        assertTrue(payload.contains("\"shape\""))
        val count = Regex("\"lat\":").findAll(payload).count()
        assertEquals(250, count)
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

    /** Polyline6 encoder, the inverse of [ValhallaParser.decodePolyline6]. */
    private fun encode(points: List<GeoPoint>): String {
        val out = StringBuilder()
        fun write(delta: Int) {
            var value = if (delta < 0) (delta shl 1).inv() else delta shl 1
            while (value >= 0x20) {
                out.append(((value and 0x1f or 0x20) + 63).toChar())
                value = value shr 5
            }
            out.append((value + 63).toChar())
        }
        var lat = 0
        var lon = 0
        for (point in points) {
            val nextLat = (point.lat * 1e6).roundToInt()
            val nextLon = (point.lon * 1e6).roundToInt()
            write(nextLat - lat)
            write(nextLon - lon)
            lat = nextLat
            lon = nextLon
        }
        return out.toString()
    }

    private fun answer(shape: List<GeoPoint>, edges: String): String =
        """{"shape": ${JsonPrimitive(encode(shape))}, "edges": [$edges]}"""

    @Test
    fun `an unlimited edge does not discard the other limits`() {
        val shape = List(4) { i -> GeoPoint(45.0 + i * 0.001, 7.6) }
        val body = answer(
            shape,
            """
            {"speed_limit": "unlimited", "begin_shape_index": 0, "end_shape_index": 1},
            {"speed_limit": null, "begin_shape_index": 1, "end_shape_index": 2},
            {"speed_limit": 50, "begin_shape_index": 2, "end_shape_index": 3}
            """.trimIndent(),
        )
        val segment = repository.parseTraceResponse(body).single()
        assertEquals(50, segment.limitKmh)
        assertEquals(222.4, segment.fromAlongMeters, 1.0)
    }

    @Test
    fun `limits are placed on the route even when the matched shape has a gap`() {
        // Straight north, 10 km. The match misses the piece from 1 to 5 km and strays at the end.
        val route = List(91) { i -> GeoPoint(45.0 + i * 0.001, 7.6) }
        val geometry = RouteGeometry(route, closed = false)
        val shape = listOf(
            route[0], route[9], // 0-1 km
            route[45], route[54], // 5-6 km
            GeoPoint(45.06, 7.61), GeoPoint(45.07, 7.61), // 800 m to the side
        )
        val body = answer(
            shape,
            """
            {"speed_limit": 130, "begin_shape_index": 0, "end_shape_index": 1},
            {"speed_limit": 50, "begin_shape_index": 2, "end_shape_index": 3},
            {"speed_limit": 30, "begin_shape_index": 4, "end_shape_index": 5}
            """.trimIndent(),
        )
        val segments = repository.parseTraceResponse(body, geometry)
        assertEquals(listOf(130, 50), segments.map { it.limitKmh })
        assertEquals(geometry.metersAt(45), segments[1].fromAlongMeters, 1.0)
        assertEquals(geometry.metersAt(54), segments[1].toAlongMeters, 1.0)
        assertNull(SpeedLimitRepository.limitAt(segments, 3_000.0))
    }

    @Test
    fun `long routes are split into dense chunks that cover the whole route`() {
        // 120 km with a vertex every 5.5 km, as on a straight motorway.
        val route = List(23) { i -> GeoPoint(45.0 + i * 0.05, 7.6) }
        val geometry = RouteGeometry(route, closed = false)
        val chunks = repository.chunksOf(route, geometry)
        assertEquals(3, chunks.size)
        assertEquals(0.0, chunks.first().fromMeters, 0.0)
        assertEquals(geometry.totalLengthMeters, chunks.last().toMeters, 0.001)
        chunks.zipWithNext().forEach { (a, b) ->
            assertEquals(a.toMeters, b.fromMeters, 0.0)
            assertEquals(a.points.last(), b.points.first())
        }
        chunks.forEach { chunk ->
            chunk.points.zipWithNext().forEach { (a, b) -> assertTrue(a.distanceTo(b) <= 510.0) }
        }
    }

    @Test
    fun `a dense route never sends more points than allowed in one request`() {
        val dense = List(10_000) { i -> GeoPoint(45.0 + i * 0.00001, 7.6) } // about 11 km
        val chunks = repository.chunksOf(dense, RouteGeometry(dense, closed = false))
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.points.size in 2..SpeedLimitRepository.CHUNK_POINTS })
    }

    @Test
    fun `a failed chunk keeps the limits of the others and partial results arrive in order`() = runBlocking {
        val route = List(23) { i -> GeoPoint(45.0 + i * 0.05, 7.6) }
        val chunks = repository.chunksOf(route, RouteGeometry(route, closed = false))
        var request = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val index = request++
            val body = answer(
                listOf(chunks[index].points[0], chunks[index].points[1]),
                """{"speed_limit": ${50 + index * 20}, "begin_shape_index": 0, "end_shape_index": 1}""",
            )
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("")
                .code(if (index == 1) 500 else 200)
                .body(body.toResponseBody()).build()
        }.build()
        val partials = ArrayList<List<Int>>()
        val limits = SpeedLimitRepository(client).fetchForRoute(route) { partial -> partials.add(partial.map { it.limitKmh }) }
        assertEquals(listOf(50, 90), limits.map { it.limitKmh })
        assertEquals(listOf(listOf(50), listOf(50, 90)), partials)
        assertEquals(chunks[2].fromMeters, limits[1].fromAlongMeters, 1.0)
    }

    @Test
    fun `limitAt handles empty segments`() {
        assertNull(SpeedLimitRepository.limitAt(emptyList<SpeedLimitSegment>(), 100.0))
    }
}
