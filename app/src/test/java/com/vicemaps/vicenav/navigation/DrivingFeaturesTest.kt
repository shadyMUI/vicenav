package com.vicemaps.vicenav.navigation

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.routing.ElevationRepository
import com.vicemaps.vicenav.routing.FasterRouteDecider
import com.vicemaps.vicenav.routing.SpeedCamera
import com.vicemaps.vicenav.routing.SpeedCameraRepository
import com.vicemaps.vicenav.routing.WeatherCodes
import com.vicemaps.vicenav.routing.WeatherKind
import com.vicemaps.vicenav.routing.WeatherRepository
import com.vicemaps.vicenav.routing.model.RouteResult
import com.vicemaps.vicenav.trips.TripHistory
import com.vicemaps.vicenav.trips.TripRecord
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DrivingFeaturesTest {
    /** Straight road heading north from Turin, one point every ~111 m. */
    private val road = List(60) { i -> GeoPoint(45.0 + i * 0.001, 7.6) }

    @Test
    fun `overspeed alert needs a sustained overshoot and does not spam`() {
        val monitor = OverspeedMonitor()
        assertFalse(monitor.onSample(54f, 50, 0)) // within tolerance
        assertFalse(monitor.onSample(60f, 50, 1_000)) // just started
        assertTrue(monitor.onSample(60f, 50, 4_000)) // sustained 3 s
        assertFalse(monitor.onSample(61f, 50, 10_000)) // same episode, too soon
        assertTrue(monitor.onSample(61f, 50, 50_000)) // repeated after 45 s
        assertFalse(monitor.onSample(45f, 50, 51_000)) // back under the limit
        assertFalse(monitor.onSample(70f, 50, 52_000))
        assertFalse(monitor.onSample(70f, 50, 55_000)) // new episode within cooldown
        assertTrue(monitor.onSample(70f, 50, 66_000))
        assertFalse(monitor.onSample(200f, null, 70_000)) // no known limit
        assertTrue(monitor.isSpeeding(56f, 50))
    }

    @Test
    fun `speed camera warning comes once inside the warning range`() {
        val alerter = SpeedCameraAlerter(listOf(SpeedCamera(GeoPoint(45.02, 7.6), 50, alongMeters = 2_000.0)))
        assertNull(alerter.onProgress(1_000.0, 50f)) // 1 km away
        val first = alerter.onProgress(1_750.0, 50f)!!
        assertTrue(first.announce)
        assertEquals(250.0, first.distanceMeters, 0.1)
        assertEquals(50, first.limitKmh)
        assertFalse(alerter.onProgress(1_800.0, 50f)!!.announce)
        assertNull(alerter.onProgress(2_100.0, 50f)) // passed
        // At motorway speed the warning starts earlier (15 s ≈ 540 m at 130 km/h).
        val fast = SpeedCameraAlerter(listOf(SpeedCamera(GeoPoint(45.02, 7.6), 130, alongMeters = 2_000.0)))
        assertNotNull(fast.onProgress(1_500.0, 130f))
    }

    @Test
    fun `speed cameras are parsed and kept only on the route`() {
        val body = """
            [
              {"lat": "45.0200", "lon": "7.6001", "type": "speed_camera", "extratags": {"maxspeed": "50"}},
              {"lat": "45.0300", "lon": "7.6500", "type": "speed_camera", "extratags": null},
              {"lat": "45.0400", "lon": "7.6000", "type": "speed_camera", "extratags": {"maxspeed": "30 mph"}}
            ]
        """.trimIndent()
        val parsed = SpeedCameraRepository.parse(body)
        assertEquals(3, parsed.size)
        val aligned = SpeedCameraRepository.alignToRoute(parsed, road)
        assertEquals(2, aligned.size) // the one 4 km to the east is dropped
        assertEquals(50, aligned[0].maxSpeedKmh)
        assertEquals(48, aligned[1].maxSpeedKmh)
        assertEquals(2_224.0, aligned[0].alongMeters, 15.0)
        assertTrue(aligned[0].alongMeters < aligned[1].alongMeters)
        val boxes = SpeedCameraRepository.boxesFor(List(200) { i -> GeoPoint(45.0 + i * 0.001, 7.6) })
        assertEquals(3, boxes.size) // ≈ 22 km of road in 8 km boxes
        val url = SpeedCameraRepository(OkHttpClient()).buildUrl(boxes.first())
        assertEquals("[highway=speed_camera]", url.queryParameter("q"))
        assertEquals("1", url.queryParameter("bounded"))
    }

    @Test
    fun `elevation profile ignores small noise`() {
        val profile = ElevationRepository.summarize(listOf(100.0, 101.0, 99.5, 110.0, 108.0, 130.0, 120.0, 121.0))
        assertEquals(30.0, profile.ascentMeters, 0.01)
        assertEquals(10.0, profile.descentMeters, 0.01)
        assertEquals(99.5, profile.minMeters, 0.0)
        assertEquals(130.0, profile.maxMeters, 0.0)
        val samples = ElevationRepository.sample(road, 100)
        assertEquals(100, samples.size)
        assertEquals(road.first(), samples.first())
        assertEquals(road.last().lat, samples.last().lat, 1e-9)
    }

    @Test
    fun `weather picks the arrival hour and describes it in Italian`() {
        val body = """
            {"hourly": {
              "time": [1766214000, 1766217600, 1766221200],
              "temperature_2m": [5.4, 6.6, 7.1],
              "weather_code": [3, 61, 0],
              "precipitation_probability": [10, 70, 0]
            }}
        """.trimIndent()
        val forecast = WeatherRepository.pick(body, 1766218000)!!
        assertEquals("7° · Pioggia 70%", forecast.label)
        assertEquals(WeatherKind.RAIN, forecast.kind)
        assertEquals("5° · Nuvoloso", WeatherRepository.pick(body, 1766214100)!!.label)
        assertNull(WeatherRepository.pick(body, 1766221200 + 5 * 3_600)) // too far after the last hour
        assertEquals(WeatherKind.STORM, WeatherCodes.kind(95))
        assertEquals("Neve", WeatherCodes.italian(73))
    }

    @Test
    fun `faster route is offered only when it saves time on a different road`() {
        val current = road
        val detour = List(60) { i -> GeoPoint(45.0 + i * 0.001, 7.61) } // parallel road ≈ 800 m east
        fun route(points: List<GeoPoint>, seconds: Double) = RouteResult(points, 6_000.0, seconds)
        assertEquals(300, FasterRouteDecider.savingSeconds(900.0, current, route(detour, 600.0)))
        assertNull(FasterRouteDecider.savingSeconds(900.0, current, route(detour, 850.0))) // saves < 2 min
        assertNull(FasterRouteDecider.savingSeconds(900.0, current, route(current, 600.0))) // same road
        assertEquals(1.0, FasterRouteDecider.sharedFraction(current, current), 0.0)
    }

    @Test
    fun `trip history keeps newest first and totals places`() {
        fun trip(id: String, title: String, meters: Double) = TripRecord(
            id = id, startedAtMillis = 0, endedAtMillis = 600_000, destinationTitle = title,
            destination = GeoPoint(45.0, 7.6), distanceMeters = meters,
        )
        var history = emptyList<TripRecord>()
        history = TripHistory.add(history, trip("1", "Grom", 2_000.0))
        history = TripHistory.add(history, trip("2", "grom ", 3_000.0))
        history = TripHistory.add(history, trip("3", "Lingotto", 5_000.0))
        assertEquals(listOf("3", "2", "1"), history.map { it.id })
        val totals = TripHistory.totals(history)
        assertEquals(3, totals.trips)
        assertEquals(10_000.0, totals.distanceMeters, 0.0)
        assertEquals(1_800L, totals.durationSeconds)
        assertEquals(2, totals.places)
        assertEquals(12.0, history.last().averageSpeedKmh, 0.01) // 2 km in 10 min
        assertFalse(TripHistory.shouldRecord(50.0, arrived = false))
        assertTrue(TripHistory.shouldRecord(50.0, arrived = true))
    }
}
