package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OsrmParserTest {

    // Trimmed OSRM response with steps=true, roundabout exit, lane guidance and missing fields.
    private val okBodyWithSteps = """
        {
          "code": "Ok",
          "routes": [
            {
              "weight_name": "routability",
              "duration": 215.4,
              "distance": 1982.1,
              "geometry": {
                "type": "LineString",
                "coordinates": [
                  [-80.140762, 25.774602],
                  [-80.140762, 25.776400],
                  [-80.139000, 25.776400],
                  [-80.137000, 25.776400]
                ]
              },
              "legs": [
                {
                  "duration": 215.4,
                  "distance": 1982.1,
                  "steps": [
                    {
                      "distance": 200.0,
                      "duration": 22.0,
                      "name": "Alton Road",
                      "ref": "FL 907",
                      "maneuver": {
                        "type": "depart",
                        "modifier": "straight",
                        "location": [-80.140762, 25.774602]
                      },
                      "intersections": [
                        {
                          "lanes": [
                            {"indications": ["left"], "valid": false},
                            {"indications": ["straight", "right"], "valid": true}
                          ]
                        }
                      ]
                    },
                    {
                      "distance": 175.0,
                      "duration": 18.0,
                      "name": "15th Street",
                      "maneuver": {
                        "type": "roundabout",
                        "modifier": "right",
                        "exit": 2,
                        "location": [-80.140762, 25.776400]
                      },
                      "intersections": []
                    },
                    {
                      "distance": 200.0,
                      "duration": 20.0,
                      "maneuver": {
                        "type": "turn",
                        "modifier": "right",
                        "location": [-80.139000, 25.776400]
                      }
                    },
                    {
                      "distance": 0.0,
                      "duration": 0.0,
                      "name": "",
                      "maneuver": {
                        "type": "arrive",
                        "location": [-80.137000, 25.776400]
                      }
                    }
                  ]
                }
              ]
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `parses geometry steps roundabouts lanes and missing fields defensively`() {
        val route = OsrmParser.parse(okBodyWithSteps, destinationName = "Ocean Drive")

        assertEquals(4, route.coordinates.size)
        assertEquals(25.774602, route.coordinates.first().lat, 1e-9)
        assertEquals(-80.140762, route.coordinates.first().lon, 1e-9)
        assertEquals(1982.1, route.totalDistanceMeters, 1e-9)
        assertEquals(215.4, route.totalDurationSeconds, 1e-9)
        assertEquals("Ocean Drive", route.destinationName)

        assertEquals(4, route.steps.size)

        val depart = route.steps[0]
        assertEquals("depart", depart.maneuverType)
        assertEquals("Alton Road", depart.roadName)
        assertEquals("FL 907", depart.roadRef)
        assertEquals(0, depart.geometryStartIndex)
        assertEquals(2, depart.lanes.size)
        assertFalse(depart.lanes[0].valid)
        assertTrue(depart.lanes[1].valid)
        assertEquals(listOf("straight", "right"), depart.lanes[1].indications)

        val roundabout = route.steps[1]
        assertEquals("roundabout", roundabout.maneuverType)
        assertEquals(2, roundabout.roundaboutExit)
        assertEquals(1, roundabout.geometryStartIndex)
        assertTrue(roundabout.lanes.isEmpty())

        val unnamedTurn = route.steps[2]
        assertEquals("", unnamedTurn.roadName)
        assertEquals("", unnamedTurn.roadRef)
        assertNull(unnamedTurn.roundaboutExit)
        assertEquals(2, unnamedTurn.geometryStartIndex)

        val arrive = route.steps[3]
        assertEquals("arrive", arrive.maneuverType)
        assertEquals(3, arrive.geometryStartIndex)
    }

    @Test
    fun `multi leg route labels intermediate arrival as waypoint and keeps final arrival`() {
        val body = """
            {
              "code": "Ok",
              "routes": [
                {
                  "distance": 2000.0,
                  "duration": 240.0,
                  "geometry": {"coordinates": [[-80.140, 25.774], [-80.138, 25.777], [-80.136, 25.780]]},
                  "legs": [
                    {"steps": [
                      {"distance": 1000.0, "duration": 120.0, "name": "Alton Road", "maneuver": {"type": "depart", "location": [-80.140, 25.774]}},
                      {"distance": 0.0, "duration": 0.0, "maneuver": {"type": "arrive", "location": [-80.138, 25.777]}}
                    ]},
                    {"steps": [
                      {"distance": 1000.0, "duration": 120.0, "name": "Lincoln Road", "maneuver": {"type": "depart", "modifier": "right", "location": [-80.138, 25.777]}},
                      {"distance": 0.0, "duration": 0.0, "maneuver": {"type": "arrive", "location": [-80.136, 25.780]}}
                    ]}
                  ]
                }
              ]
            }
        """.trimIndent()

        val route = OsrmParser.parse(body)

        assertEquals(4, route.steps.size)
        assertEquals("waypoint", route.steps[1].maneuverType)
        assertEquals("arrive", route.steps[3].maneuverType)
        assertEquals(1, route.steps[1].geometryStartIndex)
        assertEquals(1, route.steps[2].geometryStartIndex)
        assertEquals(2, route.steps[3].geometryStartIndex)
        // The side the start lies on is not a turn.
        assertEquals("depart", route.steps[2].maneuverType)
        assertEquals(null, route.steps[2].maneuverModifier)
    }

    @Test
    fun `no route code is reported as routing error`() {
        val body = """{"code":"NoRoute","message":"Impossible route between points","routes":[]}"""

        val error = assertThrows(RoutingException::class.java) { OsrmParser.parse(body) }
        assertEquals("Impossible route between points", error.message)
    }

    @Test
    fun `ok answer without routes is a routing error`() {
        assertThrows(RoutingException::class.java) { OsrmParser.parse("""{"code":"Ok","routes":[]}""") }
    }

    @Test
    fun `request url uses lon lat order geojson overview steps and alternatives`() {
        val url = OsrmRouteProvider(client = OkHttpClient())
            .buildUrl(GeoPoint(25.7746, -80.14078), GeoPoint(25.78166, -80.13037))

        assertEquals(
            "/route/v1/driving/-80.140780,25.774600;-80.130370,25.781660",
            url.encodedPath,
        )
        assertEquals("full", url.queryParameter("overview"))
        assertEquals("geojson", url.queryParameter("geometries"))
        assertEquals("true", url.queryParameter("steps"))
        assertEquals("true", url.queryParameter("alternatives"))
    }

    @Test
    fun `request url switches osrm profile for foot and bike`() {
        val provider = OsrmRouteProvider(client = OkHttpClient())

        val foot = provider.buildUrl(
            GeoPoint(25.7746, -80.14078),
            GeoPoint(25.78166, -80.13037),
            mode = TravelMode.FOOT,
        )
        val bike = provider.buildUrl(
            GeoPoint(25.7746, -80.14078),
            GeoPoint(25.78166, -80.13037),
            mode = TravelMode.BIKE,
        )

        assertEquals("routing.openstreetmap.de", foot.host)
        assertEquals("/routed-foot/route/v1/foot/-80.140780,25.774600;-80.130370,25.781660", foot.encodedPath)
        assertEquals("routing.openstreetmap.de", bike.host)
        assertEquals("/routed-bike/route/v1/bike/-80.140780,25.774600;-80.130370,25.781660", bike.encodedPath)
    }

    @Test
    fun `request url inserts waypoints between start and destination in order`() {
        val url = OsrmRouteProvider(client = OkHttpClient()).buildUrl(
            start = GeoPoint(25.7746, -80.14078),
            destination = GeoPoint(25.7900, -80.13037),
            waypoints = listOf(GeoPoint(25.78166, -80.13500), GeoPoint(25.78500, -80.13200)),
        )

        assertEquals(
            "/route/v1/driving/-80.140780,25.774600;-80.135000,25.781660;-80.132000,25.785000;-80.130370,25.790000",
            url.encodedPath,
        )
    }

    @Test
    fun `request url encodes start bearing only for the first coordinate`() {
        val url = OsrmRouteProvider(client = OkHttpClient()).buildUrl(
            start = GeoPoint(25.7746, -80.14078),
            destination = GeoPoint(25.7900, -80.13037),
            waypoints = listOf(GeoPoint(25.78166, -80.13500)),
            startBearingDeg = 359.6,
        )
        assertEquals("0,45;;", url.queryParameter("bearings"))

        val plain = OsrmRouteProvider(client = OkHttpClient()).buildUrl(
            start = GeoPoint(25.7746, -80.14078),
            destination = GeoPoint(25.7900, -80.13037),
        )
        assertNull(plain.queryParameter("bearings"))
    }

    @Test
    fun `step lanes come from the first intersection of the maneuver step`() {
        val body = """
            {
              "code": "Ok",
              "routes": [{
                "distance": 500.0,
                "duration": 60.0,
                "geometry": {"coordinates": [[-80.140, 25.774], [-80.138, 25.776]]},
                "legs": [{"steps": [
                  {
                    "distance": 500.0,
                    "duration": 60.0,
                    "maneuver": {"type": "turn", "modifier": "right", "location": [-80.140, 25.774]},
                    "intersections": [
                      {"lanes": [{"indications": ["right"], "valid": true}, {"indications": ["straight"], "valid": false}]},
                      {"lanes": [{"indications": ["left"], "valid": true}]}
                    ]
                  }
                ]}]
              }]
            }
        """.trimIndent()

        val lanes = OsrmParser.parse(body).steps.single().lanes
        assertEquals(2, lanes.size)
        assertEquals(listOf("right"), lanes[0].indications)
        assertTrue(lanes[0].valid)
    }

    @Test
    fun `parses exit codes and destination signposts`() {
        val body = """
            {
              "code": "Ok",
              "routes": [{
                "distance": 500.0,
                "duration": 40.0,
                "geometry": {"coordinates": [[9.19, 45.46], [9.20, 45.47]]},
                "legs": [{"steps": [
                  {
                    "distance": 500.0,
                    "duration": 40.0,
                    "exits": "12A",
                    "destinations": "A4: Venezia, Bergamo",
                    "maneuver": {"type": "off ramp", "modifier": "slight right", "location": [9.19, 45.46]}
                  }
                ]}]
              }]
            }
        """.trimIndent()
        val step = OsrmParser.parse(body).steps.single()
        assertEquals("12A", step.exitCode)
        assertEquals("A4: Venezia, Bergamo", step.destinationSign)
    }

    @Test
    fun `parseAll keeps alternatives in order and skips routes without geometry`() {
        val body = """
            {
              "code": "Ok",
              "routes": [
                {
                  "distance": 1000.0,
                  "duration": 120.0,
                  "geometry": {"coordinates": [[-80.140, 25.774], [-80.138, 25.776]]},
                  "legs": [{"steps": [{"distance": 1000.0, "duration": 120.0, "maneuver": {"type": "depart", "location": [-80.140, 25.774]}}, {"distance": 0.0, "duration": 0.0, "maneuver": {"type": "arrive", "location": [-80.138, 25.776]}}]}]
                },
                {
                  "distance": 1100.0,
                  "duration": 135.0,
                  "geometry": {"coordinates": [[-80.140, 25.774], [-80.137, 25.777]]},
                  "legs": [{"steps": [{"distance": 1100.0, "duration": 135.0, "maneuver": {"type": "depart", "location": [-80.140, 25.774]}}, {"distance": 0.0, "duration": 0.0, "maneuver": {"type": "arrive", "location": [-80.137, 25.777]}}]}]
                },
                {"distance": 0.0, "duration": 0.0, "geometry": {"coordinates": []}, "legs": []}
              ]
            }
        """.trimIndent()

        val routes = OsrmParser.parseAll(body, destinationName = "Miami")

        assertEquals(2, routes.size)
        assertEquals(1000.0, routes[0].totalDistanceMeters, 1e-9)
        assertEquals(120.0, routes[0].totalDurationSeconds, 1e-9)
        assertEquals(1100.0, routes[1].totalDistanceMeters, 1e-9)
        assertEquals("Miami", routes[1].destinationName)
        assertEquals(2, routes[1].steps.size)
    }
}
