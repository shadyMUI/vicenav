package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ValhallaParserTest {

    // Polyline6 of (25.774600,-80.140780) (25.776400,-80.140000) (25.776400,-80.137000).
    private val shape = "o_ddp@v}kzwCooBwo@?ozD"

    private val okBody = """
        {
          "trip": {
            "summary": {"length": 1.25, "time": 120.0},
            "legs": [{
              "shape": "$shape",
              "summary": {"length": 1.25, "time": 120.0},
              "maneuvers": [
                {"type": 1, "length": 0.2, "time": 20.0, "street_names": ["Alton Road"], "begin_shape_index": 0, "end_shape_index": 1},
                {"type": 26, "length": 0.1, "time": 10.0, "street_names": ["Piazza Diaz"], "begin_shape_index": 1, "end_shape_index": 1, "roundabout_exit_count": 2},
                {"type": 10, "length": 0.95, "time": 90.0, "street_names": ["15th Street"], "begin_shape_index": 1, "end_shape_index": 2},
                {"type": 4, "length": 0.0, "time": 0.0, "begin_shape_index": 2, "end_shape_index": 2}
              ]
            }]
          },
          "alternates": [{
            "trip": {
              "summary": {"length": 1.5, "time": 140.0},
              "legs": [{
                "shape": "$shape",
                "maneuvers": [
                  {"type": 1, "length": 1.5, "time": 140.0, "street_names": ["Alton Road"], "begin_shape_index": 0, "end_shape_index": 2},
                  {"type": 4, "length": 0.0, "time": 0.0, "begin_shape_index": 2, "end_shape_index": 2}
                ]
              }]
            }
          }]
        }
    """.trimIndent()

    @Test
    fun `decodes polyline6 shape and maps valhalla maneuvers`() {
        val route = ValhallaParser.parseAll(okBody, destinationName = "Ocean Drive").first()

        assertEquals(3, route.coordinates.size)
        assertEquals(25.7746, route.coordinates[0].lat, 1e-6)
        assertEquals(-80.14078, route.coordinates[0].lon, 1e-6)
        assertEquals(-80.137, route.coordinates[2].lon, 1e-6)
        assertEquals(1250.0, route.totalDistanceMeters, 1e-6)
        assertEquals(120.0, route.totalDurationSeconds, 1e-6)
        assertEquals("Ocean Drive", route.destinationName)
        assertEquals(25.7764, route.destinationLocation.lat, 1e-6)
        assertEquals(-80.137, route.destinationLocation.lon, 1e-6)

        assertEquals(4, route.steps.size)
        assertEquals("depart", route.steps[0].maneuverType)
        assertEquals("Alton Road", route.steps[0].roadName)
        assertEquals(200.0, route.steps[0].distanceMeters, 1e-6)

        val roundabout = route.steps[1]
        assertEquals("roundabout", roundabout.maneuverType)
        assertEquals(2, roundabout.roundaboutExit)
        assertEquals(1, roundabout.geometryStartIndex)

        val turn = route.steps[2]
        assertEquals("turn", turn.maneuverType)
        assertEquals("right", turn.maneuverModifier)
        assertEquals("15th Street", turn.roadName)

        assertEquals("arrive", route.steps[3].maneuverType)
        assertEquals(2, route.steps[3].geometryStartIndex)
    }

    @Test
    fun `keeps alternates in order`() {
        val routes = ValhallaParser.parseAll(okBody)
        assertEquals(2, routes.size)
        assertEquals(1250.0, routes[0].totalDistanceMeters, 1e-6)
        assertEquals(1500.0, routes[1].totalDistanceMeters, 1e-6)
    }

    @Test
    fun `multi leg marks intermediate arrival as waypoint`() {
        val body = """
            {
              "trip": {
                "legs": [
                  {"shape": "$shape", "summary": {"length": 0.5, "time": 60.0}, "maneuvers": [
                    {"type": 1, "length": 0.5, "time": 60.0, "street_names": ["A"], "begin_shape_index": 0, "end_shape_index": 2},
                    {"type": 4, "length": 0.0, "time": 0.0, "begin_shape_index": 2, "end_shape_index": 2}
                  ]},
                  {"shape": "$shape", "summary": {"length": 0.5, "time": 60.0}, "maneuvers": [
                    {"type": 2, "length": 0.5, "time": 60.0, "street_names": ["B"], "begin_shape_index": 0, "end_shape_index": 2},
                    {"type": 4, "length": 0.0, "time": 0.0, "begin_shape_index": 2, "end_shape_index": 2}
                  ]}
                ]
              }
            }
        """.trimIndent()
        val route = ValhallaParser.parseAll(body).first()
        assertEquals(4, route.steps.size)
        assertEquals("waypoint", route.steps[1].maneuverType)
        assertEquals("depart" to null, route.steps[2].maneuverType to route.steps[2].maneuverModifier)
        assertEquals("arrive", route.steps[3].maneuverType)
        assertEquals(1000.0, route.totalDistanceMeters, 1e-6)
    }

    @Test
    fun `error response without trip throws routing error`() {
        val body = """{"error_code": 171, "error": "No suitable edges", "status_message": "No path could be found"}"""
        val error = assertThrows(RoutingException::class.java) { ValhallaParser.parseAll(body) }
        assertEquals("No path could be found", error.message)
    }

    @Test
    fun `request json carries filters only when active`() {
        val provider = ValhallaRouteProvider(client = OkHttpClient())
        val start = GeoPoint(45.4642, 9.19)
        val end = GeoPoint(44.4949, 11.3426)

        val plain = provider.buildRequestJson(start, end)
        assertTrue(!plain.contains("costing_options"))
        assertTrue(!plain.contains("use_tolls"))

        val filtered = provider.buildRequestJson(start, end, avoidTolls = true, avoidMotorways = true)
        assertTrue(filtered.contains("\"use_tolls\":0"))
        assertTrue(filtered.contains("\"use_highways\":0"))
        assertTrue(filtered.contains("\"costing\":\"auto\""))

        val onlyTolls = provider.buildRequestJson(start, end, avoidTolls = true)
        assertTrue(onlyTolls.contains("\"use_tolls\":0"))
        assertTrue(!onlyTolls.contains("use_highways"))

        val withHeading = provider.buildRequestJson(start, end, startBearingDeg = 123.4)
        assertTrue(withHeading.contains("\"heading\":123"))
        assertTrue(withHeading.contains("\"heading_tolerance\":45"))
    }

    @Test
    fun `maps valhalla ramps exits and merges accurately`() {
        val body = """
            {
              "trip": {
                "summary": {"length": 1.0, "time": 60.0},
                "legs": [{
                  "shape": "$shape",
                  "maneuvers": [
                    {"type": 18, "length": 0.2, "time": 10.0, "begin_shape_index": 0, "end_shape_index": 1},
                    {"type": 20, "length": 0.2, "time": 10.0, "begin_shape_index": 1, "end_shape_index": 1},
                    {"type": 37, "length": 0.3, "time": 20.0, "begin_shape_index": 1, "end_shape_index": 2},
                    {"type": 38, "length": 0.3, "time": 20.0, "begin_shape_index": 2, "end_shape_index": 2}
                  ]
                }]
              }
            }
        """.trimIndent()
        val steps = ValhallaParser.parseAll(body).first().steps
        assertEquals("on ramp" to "right", steps[0].maneuverType to steps[0].maneuverModifier)
        assertEquals("off ramp" to "right", steps[1].maneuverType to steps[1].maneuverModifier)
        assertEquals("merge" to "right", steps[2].maneuverType to steps[2].maneuverModifier)
        assertEquals("merge" to "left", steps[3].maneuverType to steps[3].maneuverModifier)
    }

    @Test
    fun `parses valhalla exit number and signpost elements`() {
        val body = """
            {
              "trip": {
                "summary": {"length": 0.5, "time": 30.0},
                "legs": [{
                  "shape": "$shape",
                  "maneuvers": [
                    {
                      "type": 20,
                      "length": 0.5,
                      "time": 30.0,
                      "begin_shape_index": 0,
                      "end_shape_index": 2,
                      "sign": {
                        "exit_number_elements": [{"text": "4B"}],
                        "exit_branch_elements": [{"text": "A51"}],
                        "exit_toward_elements": [{"text": "Milano Est"}, {"text": "Bologna"}]
                      }
                    }
                  ]
                }]
              }
            }
        """.trimIndent()
        val step = ValhallaParser.parseAll(body).first().steps.single()
        assertEquals("4B", step.exitCode)
        assertEquals("A51 • Milano Est", step.destinationSign)
    }
}
