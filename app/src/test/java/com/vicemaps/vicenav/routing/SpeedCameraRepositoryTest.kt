package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedCameraRepositoryTest {
    @Test
    fun `every camera is requested, also those that look alike`() {
        val box = SpeedCameraRepository.boxesFor(listOf(GeoPoint(45.0, 7.6), GeoPoint(45.01, 7.6))).single()
        assertEquals("0", SpeedCameraRepository(OkHttpClient()).buildUrl(box).queryParameter("dedupe"))
    }

    @Test
    fun `cameras are reported box by box from the start of the route`() = runBlocking {
        // 15 km north: two boxes of 8 km.
        val route = List(136) { i -> GeoPoint(45.0 + i * 0.001, 7.6) }
        val answers = listOf(
            """[{"lat": "45.0200", "lon": "7.6000", "type": "speed_camera", "extratags": {"maxspeed": "50"}}]""",
            """[{"lat": "45.0200", "lon": "7.6000", "type": "speed_camera", "extratags": {"maxspeed": "50"}},
                {"lat": "45.1000", "lon": "7.6000", "type": "speed_camera", "extratags": {"maxspeed": "90"}}]""",
        )
        var request = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(answers[request++].toResponseBody()).build()
        }.build()
        val partials = ArrayList<List<Int?>>()
        val cameras = SpeedCameraRepository(client).camerasAlong(route) { known -> partials.add(known.map { it.maxSpeedKmh }) }
        assertEquals(listOf(listOf(50), listOf(50, 90)), partials)
        assertEquals(listOf(50, 90), cameras.map { it.maxSpeedKmh })
        assertEquals(2_226.0, cameras[0].alongMeters, 5.0)
    }
}
