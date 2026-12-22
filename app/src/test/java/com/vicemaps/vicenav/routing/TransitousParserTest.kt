package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TransitousParserTest {
    private val itineraryJson = """
        {
          "itineraries": [
            {
              "duration": 1020,
              "endTime": "2026-12-18T22:34:00Z",
              "legs": [
                {
                  "mode": "WALK",
                  "duration": 120,
                  "distance": 79.0,
                  "from": {"name": "START", "lat": 45.4642, "lon": 9.19},
                  "to": {"name": "DUOMO M1", "lat": 45.4645, "lon": 9.1905},
                  "legGeometry": {"points": "_tcdbZ_echnDozDowH", "precision": 7}
                },
                {
                  "mode": "SUBWAY",
                  "duration": 420,
                  "distance": null,
                  "from": {"name": "DUOMO M1", "lat": 45.4645, "lon": 9.1905},
                  "to": {"name": "LORETO M1", "lat": 45.47, "lon": 9.20},
                  "headsign": "sesto 1 maggio fs",
                  "routeShortName": "M1",
                  "routeLongName": "Sesto 1 Maggio FS - Rho Fiera",
                  "intermediateStops": [
                    {"name": "SAN BABILA"},
                    {"name": "PALESTRO"},
                    {"name": "PORTA VENEZIA"},
                    {"name": "LIMA"}
                  ],
                  "legGeometry": {"points": "ooidbZo}lhnDoljBopxD", "precision": 7}
                },
                {
                  "mode": "WALK",
                  "duration": 480,
                  "distance": 517.0,
                  "from": {"name": "LORETO M1", "lat": 45.47, "lon": 9.20},
                  "to": {"name": "END", "lat": 45.4705, "lon": 9.2007},
                  "legGeometry": {"points": "_}tgbZ_ofnnDowHotL", "precision": 7}
                }
              ]
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `decodes polyline with precision 5 and 7`() {
        val classic = TransitousParser.decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@", precision = 5)
        assertEquals(3, classic.size)
        assertEquals(38.5, classic[0].lat, 1e-5)
        assertEquals(-120.2, classic[0].lon, 1e-5)
        assertEquals(43.252, classic[2].lat, 1e-5)
        assertEquals(-126.453, classic[2].lon, 1e-5)

        val m7 = TransitousParser.decodePolyline("_tcdbZ_echnDozDowH", precision = 7)
        assertEquals(2, m7.size)
        assertEquals(45.4642, m7[0].lat, 1e-6)
        assertEquals(9.19, m7[0].lon, 1e-6)
        assertEquals(45.4645, m7[1].lat, 1e-6)
        assertEquals(9.1905, m7[1].lon, 1e-6)
    }

    @Test
    fun `parses walk transit walk itinerary into guidance steps`() {
        val route = TransitousParser.parseAll(
            itineraryJson,
            destinationName = "Miami",
            destinationLocation = GeoPoint(45.4705, 9.2007),
        ).single()

        assertEquals(1020.0, route.totalDurationSeconds, 1e-9)
        assertEquals(4, route.coordinates.size)
        assertEquals(45.4642, route.coordinates.first().lat, 1e-6)
        assertEquals(45.4705, route.coordinates.last().lat, 1e-6)
        assertTrue(route.totalDistanceMeters > 596.0)
        assertEquals("M1", route.summary)

        assertEquals(
            listOf("depart", "walk", "transit", "walk", "arrive"),
            route.steps.map { it.maneuverType },
        )
        assertEquals("DUOMO M1", route.steps[1].roadName)
        assertEquals("M1", route.steps[2].roadName)
        assertEquals("sesto 1 maggio fs", route.steps[2].headsign)
        assertEquals(5, route.steps[2].transitStopsCount)
        assertEquals("LORETO M1", route.steps[2].transitAlightStop)
        assertEquals(java.time.Instant.parse("2026-12-18T22:34:00Z").toEpochMilli(), route.arrivalEpochMillis)
        assertEquals("Miami", route.steps[3].roadName)
        assertEquals(0, route.steps[1].geometryStartIndex)
        assertEquals(1, route.steps[2].geometryStartIndex)
        assertEquals(2, route.steps[3].geometryStartIndex)
        assertEquals(3, route.steps[4].geometryStartIndex)
        assertEquals("Miami", route.steps[4].roadName)
    }

    @Test
    fun `deduplicates identical itineraries and keeps different lines`() {
        val leg = """
            {"mode":"WALK","duration":60,"distance":50.0,"from":{"name":"START","lat":45.46,"lon":9.19},"to":{"name":"STOP","lat":45.461,"lon":9.191},"legGeometry":{"points":"_tcdbZ_echnDozDowH","precision":7}}
        """.trimIndent()
        val subway = """
            {"mode":"SUBWAY","duration":300,"routeShortName":"M1","from":{"name":"STOP","lat":45.461,"lon":9.191},"to":{"name":"END","lat":45.47,"lon":9.20},"legGeometry":{"points":"ooidbZo}lhnDoljBopxD","precision":7}}
        """.trimIndent()
        val bus = """
            {"mode":"BUS","duration":500,"routeShortName":"14","from":{"name":"STOP","lat":45.461,"lon":9.191},"to":{"name":"END","lat":45.47,"lon":9.20},"legGeometry":{"points":"ooidbZo}lhnDoljBopxD","precision":7}}
        """.trimIndent()
        val body = """
            {"itineraries":[
              {"duration":360,"legs":[$leg,$subway]},
              {"duration":360,"legs":[$leg,$subway]},
              {"duration":560,"legs":[$leg,$bus]}
            ]}
        """.trimIndent()

        val routes = TransitousParser.parseAll(body)

        assertEquals(2, routes.size)
        assertEquals("M1", routes[0].summary)
        assertEquals("14", routes[1].summary)
    }

    @Test
    fun `waits between legs count in the steps and in the remaining time`() {
        fun leg(mode: String, start: String, end: String, seconds: Int) = """
            {"mode":"$mode","duration":$seconds,"startTime":"$start","endTime":"$end","routeShortName":"$mode",
             "from":{"name":"A","lat":45.46,"lon":9.19},"to":{"name":"B","lat":45.47,"lon":9.20}}
        """.trimIndent()
        val legs = listOf(
            leg("WALK", "2026-12-18T10:00:00Z", "2026-12-18T10:05:00Z", 300),
            leg("BUS", "2026-12-18T10:15:00Z", "2026-12-18T10:30:00Z", 900), // 10 min wait before
            leg("SUBWAY", "2026-12-18T10:40:00Z", "2026-12-18T10:50:00Z", 600), // and again
        )
        val body = """
            {"itineraries":[{"duration":3000,"startTime":"2026-12-18T10:00:00Z","endTime":"2026-12-18T10:50:00Z",
             "legs":[${legs.joinToString(",")}]}]}
        """.trimIndent()
        val route = TransitousParser.parseAll(body).single()

        assertEquals(listOf(0.0, 900.0, 1_500.0, 600.0, 0.0), route.steps.map { it.durationSeconds })
        assertEquals(route.totalDurationSeconds, route.steps.sumOf { it.durationSeconds }, 1e-9)
        val departure = java.time.Instant.parse("2026-12-18T10:00:00Z").toEpochMilli()
        assertEquals(departure, route.departureEpochMillis)
        assertEquals(2_400.0, route.remainingSeconds(departure + 600_000L, estimated = 1.0), 1e-9)
        assertEquals(0.0, route.remainingSeconds(departure + 9_000_000L, estimated = 1.0), 1e-9)
        assertEquals(42.0, route.copy(arrivalEpochMillis = null).remainingSeconds(departure, estimated = 42.0), 1e-9)
    }

    @Test
    fun `empty itineraries are reported as routing error`() {
        val error = assertThrows(RoutingException::class.java) {
            TransitousParser.parseAll("""{"itineraries":[]}""")
        }
        assertEquals("Nessun mezzo pubblico trovato", error.message)
    }

    @Test
    fun `transit url calls plan endpoint with fromPlace and toPlace`() {
        val url = TransitRouteProvider(client = OkHttpClient())
            .buildUrl(GeoPoint(45.4642, 9.19), GeoPoint(45.4867, 9.2111))

        assertEquals("/api/v1/plan", url.encodedPath)
        assertEquals("45.464200,9.190000", url.queryParameter("fromPlace"))
        assertEquals("45.486700,9.211100", url.queryParameter("toPlace"))
        assertEquals("3", url.queryParameter("numItineraries"))
        assertEquals("false", url.queryParameter("detailedTransfers"))
    }
}
