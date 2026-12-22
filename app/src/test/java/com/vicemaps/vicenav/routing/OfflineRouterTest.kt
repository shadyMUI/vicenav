package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.map.MvtFeature
import com.vicemaps.vicenav.map.MvtLayer
import com.vicemaps.vicenav.map.MvtReader
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.sinh

class OfflineRouterTest {
    private val tx = 8541
    private val ty = 5888

    private fun line(cls: String, vararg xy: Int, oneway: Int = 0, brunnel: String? = null): MvtFeature {
        val tags = HashMap<String, Any>()
        tags["class"] = cls
        if (oneway != 0) tags["oneway"] = oneway.toLong()
        if (brunnel != null) tags["brunnel"] = brunnel
        return MvtFeature(null, 2, tags, listOf(xy))
    }

    private fun named(name: String, vararg xy: Int) = MvtFeature(null, 2, mapOf("name" to name), listOf(xy))

    private fun point(px: Int, py: Int): GeoPoint {
        val n = (1 shl 14).toDouble()
        val lon = (tx + px / 4096.0) / n * 360.0 - 180.0
        val lat = Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * (ty + py / 4096.0) / n))))
        return GeoPoint(lat, lon)
    }

    /**
     * Grid: Via Est-Ovest (y=2000) crosses Via Nord-Sud (x=2000) with no shared vertex; Via
     * Corta starts at (3000, 2001), 1 unit off Via Est-Ovest (a T-junction the tile lost); a
     * bridge passes over Via Nord-Sud without touching it.
     */
    private fun graph(mode: TravelMode, extra: List<MvtFeature> = emptyList()): RoadGraph {
        val roads = listOf(
            line("tertiary", 500, 2000, 3500, 2000),
            line("minor", 2000, 500, 2000, 3500),
            line("minor", 3000, 2001, 3000, 3500),
            line("primary", 1500, 3000, 2500, 3000, brunnel = "bridge"),
        ) + extra
        val names = listOf(
            named("Via Est-Ovest", 500, 2000, 3500, 2000),
            named("Via Nord-Sud", 2000, 500, 2000, 3500),
            named("Via Corta", 3000, 2001, 3000, 3500),
        )
        val builder = RoadGraphBuilder(mode)
        builder.addTile(tx, ty, MvtLayer("transportation", 4096, roads), MvtLayer("transportation_name", 4096, names))
        return builder.build()
    }

    private val router = OfflineRouter(fetchTile = { _, _, _ -> null })

    @Test
    fun `routes through a crossing and a t-junction missing from the tile`() {
        val leg = router.legOn(graph(TravelMode.CAR), point(2000, 600), point(3000, 3400), TravelMode.CAR)
        val result = router.assemble(listOf(leg), "Destinazione")
        assertTrue(result.isOffline)
        // From the start projected on the road: 1400 (south) + 1000 (east) + 1399 (south) units of ≈0.422 m.
        assertEquals(3_799 * 0.4222, result.totalDistanceMeters, 15.0)
        val types = result.steps.map { it.maneuverType }
        assertEquals("depart", types.first())
        assertEquals("arrive", types.last())
        val turns = result.steps.filter { it.maneuverType == "turn" }
        assertEquals(listOf("left", "right"), turns.map { it.maneuverModifier }) // heading south: east is left
        assertEquals(listOf("Via Est-Ovest", "Via Corta"), turns.map { it.roadName })
        assertEquals("Via Nord-Sud", result.steps.first().roadName)
        assertEquals("Destinazione", result.steps.last().roadName)
        assertEquals(result.totalDistanceMeters, result.steps.sumOf { it.distanceMeters }, 1.0)
        result.steps.zipWithNext().forEach { (a, b) -> assertTrue(a.geometryStartIndex <= b.geometryStartIndex) }
    }

    @Test
    fun `one way streets are respected by car but not on foot`() {
        val oneway = listOf(line("minor", 3500, 1000, 3500, 3000, oneway = 1)) // south only (y grows south)
        val carGraph = graph(TravelMode.CAR, oneway)
        val from = point(3500, 2900)
        val to = point(3500, 1100)
        try {
            router.legOn(carGraph, from, to, TravelMode.CAR)
            fail("north against the one-way street must not be possible by car")
        } catch (expected: OfflineRoutingException) {
        }
        assertNotNull(router.legOn(graph(TravelMode.FOOT, oneway), from, to, TravelMode.FOOT))
    }

    @Test
    fun `bridges do not connect to the roads they pass over and paths are foot only`() {
        val carGraph = graph(TravelMode.CAR)
        // The bridge only passes over Via Nord-Sud: there is no way down from it.
        try {
            router.legOn(carGraph, point(1600, 3000), point(2000, 3400), TravelMode.CAR)
            fail("the bridge must not be connected to the road below")
        } catch (expected: OfflineRoutingException) {
        }
        val bridge = carGraph.snap(point(1600, 3000), 5.0).first().edge
        val below = carGraph.snap(point(2000, 3400), 5.0).first().edge
        assertNotEquals(carGraph.component(bridge), carGraph.component(below))
        // Driving under the bridge stays on Via Nord-Sud (≈200 units, no detour).
        val under = router.legOn(carGraph, point(2000, 2900), point(2000, 3100), TravelMode.CAR)
        assertEquals(200 * 0.4222, under.meters, 2.0)
        assertEquals(listOf("depart", "arrive"), under.steps.map { it.maneuverType })
        val path = listOf(line("path", 100, 100, 100, 3900))
        val car = graph(TravelMode.CAR, path).snap(point(100, 2000), 50.0)
        val foot = graph(TravelMode.FOOT, path).snap(point(100, 2000), 50.0)
        assertTrue(car.isEmpty())
        assertEquals(1, foot.size)
        assertEquals(0.0, foot.single().meters, 0.5)
    }

    @Test
    fun `corridor tiles cover the line and long legs are refused`() {
        val from = GeoPoint(45.07, 7.68)
        val tiles = OfflineRouter.corridorTiles(from, GeoPoint(45.12, 7.75))
        assertTrue(tiles.isNotEmpty())
        assertTrue(tiles.size <= 260)
        assertNull(tiles.firstOrNull { (x, _) -> x < 8000 })
        runBlocking {
            try {
                router.route(from, GeoPoint(46.07, 11.12), emptyList(), TravelMode.CAR, "Trento")
                fail("legs over the limit must be refused")
            } catch (expected: OfflineRoutingException) {
                assertTrue(expected.message!!.contains("60 km"))
            }
        }
        assertEquals("slight right", OfflineRouter.modifierFor(40.0))
        assertEquals("sharp left", OfflineRouter.modifierFor(-150.0))
    }

    @Test
    fun `mvt geometry commands decode into absolute parts`() {
        // MoveTo(2,2) LineTo(+3,+0)(+0,+4); MoveTo(+1,+1) LineTo(+2,+0)
        val zig = { n: Int -> (n shl 1) xor (n shr 31) }
        val commands = intArrayOf(9, zig(2), zig(2), 18, zig(3), zig(0), zig(0), zig(4), 9, zig(1), zig(1), 10, zig(2), zig(0))
        val parts = MvtReader.decodeGeometry(commands)
        assertEquals(2, parts.size)
        assertEquals(listOf(2, 2, 5, 2, 5, 6), parts[0].toList())
        assertEquals(listOf(6, 7, 8, 7), parts[1].toList())
    }
}
