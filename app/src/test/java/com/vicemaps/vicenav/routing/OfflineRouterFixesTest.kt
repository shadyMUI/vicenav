package com.vicemaps.vicenav.routing

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.map.MvtFeature
import com.vicemaps.vicenav.map.MvtLayer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.sinh

/** Synthetic road networks for maneuvers, junction repair, tile borders and search (1 unit ≈ 0.42 m). */
class OfflineRouterFixesTest {
    private val tx = 8541
    private val ty = 5888
    private val router = OfflineRouter(fetchTile = { _, _, _ -> null })

    private fun line(
        cls: String,
        vararg xy: Int,
        oneway: Int = 0,
        ramp: Boolean = false,
        brunnel: String? = null,
    ): MvtFeature {
        val tags = HashMap<String, Any>()
        tags["class"] = cls
        if (oneway != 0) tags["oneway"] = oneway.toLong()
        if (ramp) tags["ramp"] = 1L
        if (brunnel != null) tags["brunnel"] = brunnel
        return MvtFeature(null, 2, tags, listOf(xy))
    }

    private fun named(name: String, vararg xy: Int) = MvtFeature(null, 2, mapOf("name" to name), listOf(xy))

    /** Point in units of tile [tx], [ty]; x over 4096 lies in the next tile. */
    private fun point(px: Int, py: Int): GeoPoint {
        val n = (1 shl 14).toDouble()
        val lon = (tx + px / 4096.0) / n * 360.0 - 180.0
        val lat = Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * (ty + py / 4096.0) / n))))
        return GeoPoint(lat, lon)
    }

    private fun roads(features: List<MvtFeature>) = MvtLayer("transportation", 4096, features)
    private fun labels(features: List<MvtFeature>) = MvtLayer("transportation_name", 4096, features)

    private fun graph(roads: List<MvtFeature>, names: List<MvtFeature> = emptyList()): RoadGraph {
        val builder = RoadGraphBuilder(TravelMode.CAR)
        builder.addTile(tx, ty, roads(roads), labels(names))
        return builder.build()
    }

    private fun maneuvers(graph: RoadGraph, from: GeoPoint, to: GeoPoint): List<Pair<String, String?>> =
        router.legOn(graph, from, to, TravelMode.CAR).steps.map { it.maneuverType to it.maneuverModifier }

    private fun RoadGraph.componentAt(x: Int, y: Int): Int = component(snap(point(x, y), 5.0).first().edge)

    // region Maneuvers

    /** Motorway heading east with an unnamed exit leaving at 10 degrees to the right (south). */
    private fun motorwayWithExit() = graph(
        roads = listOf(
            line("motorway", 500, 2000, 3900, 2000, oneway = 1),
            line("motorway", 1500, 2000, 2500, 2176, 3400, 2335, oneway = 1, ramp = true),
        ),
        names = listOf(named("A4", 500, 2000, 3900, 2000)),
    )

    @Test
    fun `an unnamed shallow motorway exit is announced`() {
        assertEquals(
            listOf("depart" to null, "off ramp" to "slight right", "arrive" to null),
            maneuvers(motorwayWithExit(), point(700, 2000), point(3300, 2317)),
        )
    }

    @Test
    fun `an exit that is passed by is not announced`() {
        assertEquals(
            listOf("depart" to null, "arrive" to null),
            maneuvers(motorwayWithExit(), point(700, 2000), point(3800, 2000)),
        )
    }

    @Test
    fun `the exit is announced also right after the start`() {
        assertEquals(
            listOf("depart" to null, "off ramp" to "slight right", "arrive" to null),
            maneuvers(motorwayWithExit(), point(1470, 2000), point(3300, 2317)), // 13 m before
        )
    }

    @Test
    fun `a ramp dividing into two ramps is a fork`() {
        val network = graph(
            listOf(
                line("motorway", 500, 2000, 1500, 2000, oneway = 1, ramp = true),
                line("motorway", 1500, 2000, 3400, 1665, oneway = 1, ramp = true),
                line("motorway", 1500, 2000, 3400, 2335, oneway = 1, ramp = true),
            ),
        )
        assertEquals("fork" to "slight left", maneuvers(network, point(700, 2000), point(3000, 1736))[1])
        assertEquals("fork" to "slight right", maneuvers(network, point(700, 2000), point(3000, 2264))[1])
    }

    @Test
    fun `a turn close to the start is kept`() {
        val network = graph(
            listOf(line("minor", 500, 2000, 3500, 2000), line("minor", 2000, 500, 2000, 3500)),
        )
        // Heading south, 15 m before the crossing.
        assertEquals(
            listOf("depart" to null, "turn" to "left", "arrive" to null),
            maneuvers(network, point(2000, 1964), point(2800, 2000)),
        )
    }

    @Test
    fun `the way from an off road start to the junction is not a turn`() {
        val network = graph(
            listOf(
                line("minor", 2000, 2000, 2000, 3500),
                line("minor", 2000, 2000, 2400, 2000, 3500, 2000),
                line("minor", 2000, 2000, 3000, 1000),
            ),
        )
        // The nearest road position is the junction itself, 60 m to the south east.
        assertEquals(
            listOf("depart" to null, "arrive" to null),
            maneuvers(network, point(1900, 1900), point(2800, 2000)),
        )
    }

    @Test
    fun `a turn close to a change of name replaces it`() {
        val network = graph(
            roads = listOf(
                line("minor", 500, 2000, 1950, 2000, 2000, 2000, 2000, 2012, 2000, 3500),
                line("minor", 1950, 2000, 1950, 1000),
                line("minor", 2000, 2000, 2000, 1000),
            ),
            names = listOf(
                named("Via A", 500, 2000, 1950, 2000),
                named("Via B", 1950, 2000, 2000, 2000, 2000, 2012, 2000, 3500),
            ),
        )
        assertEquals(
            listOf("depart" to null, "turn" to "right", "arrive" to null),
            maneuvers(network, point(700, 2000), point(2000, 3000)),
        )
    }

    @Test
    fun `steps of a route with stops add up to its duration and length`() {
        val network = graph(listOf(line("minor", 500, 2000, 3500, 2000)))
        val legs = listOf(
            router.legOn(network, point(700, 2000), point(1800, 2000), TravelMode.CAR),
            router.legOn(network, point(1800, 2000), point(3300, 2000), TravelMode.CAR),
        )
        val route = router.assemble(legs, "Destinazione")
        assertEquals(listOf("depart", "waypoint", "arrive"), route.steps.map { it.maneuverType })
        assertEquals(route.totalDurationSeconds, route.steps.sumOf { it.durationSeconds }, 1e-6)
        assertEquals(route.totalDistanceMeters, route.steps.sumOf { it.distanceMeters }, 1e-6)
        assertEquals(legs[1].seconds, route.steps[1].durationSeconds, 1e-6)
    }

    // endregion

    // region Junction repair

    @Test
    fun `an end shared by two side roads joins the main road`() {
        val network = graph(
            listOf(
                line("tertiary", 500, 2000, 3500, 2000),
                line("minor", 1000, 2000, 800, 1000),
                line("service", 1000, 2000, 1200, 1000),
            ),
        )
        assertEquals(network.componentAt(3000, 2000), network.componentAt(800, 1000))
        assertEquals(network.componentAt(3000, 2000), network.componentAt(1200, 1000))
    }

    @Test
    fun `a bend lying on another road joins it unless it is on a bridge`() {
        fun network(brunnel: String?) = graph(
            listOf(
                line("tertiary", 500, 2000, 3500, 2000),
                line("minor", 1000, 1000, 1200, 2000, 1400, 1000, brunnel = brunnel),
            ),
        )
        val ground = network(null)
        assertEquals(ground.componentAt(3000, 2000), ground.componentAt(1000, 1000))
        val viaduct = network("bridge")
        assertNotEquals(viaduct.componentAt(3000, 2000), viaduct.componentAt(1000, 1000))
    }

    @Test
    fun `a dead end below a bridge or above a tunnel is not joined to it`() {
        for (brunnel in listOf("bridge", "tunnel")) {
            val network = graph(
                listOf(
                    line("primary", 1500, 3000, 2500, 3000, brunnel = brunnel),
                    line("service", 1800, 3500, 1800, 3002),
                    line("minor", 2500, 2500, 2500, 3500), // where it comes back to the ground
                    line("primary", 2000, 3000, 2000, 2600, brunnel = brunnel), // ramp on the same level
                ),
            )
            assertNotEquals(network.componentAt(1600, 3000), network.componentAt(1800, 3400))
            assertEquals(network.componentAt(1600, 3000), network.componentAt(2500, 2600))
            assertEquals(network.componentAt(1600, 3000), network.componentAt(2000, 2700))
        }
    }

    // endregion

    // region Tile borders

    /** The same road in two tiles, cut 5 units apart on a border it crosses at 10 degrees. */
    private fun twoTiles(secondOneway: Int): RoadGraph {
        val builder = RoadGraphBuilder(TravelMode.CAR)
        builder.addTile(tx, ty, roads(listOf(line("primary", 3920, 1000, 4114, 2100, oneway = 1))), null)
        builder.addTile(tx + 1, ty, roads(listOf(line("primary", -64, 1640, 176, 3000, oneway = secondOneway))), null)
        return builder.build()
    }

    @Test
    fun `a road crossing a tile border at a shallow angle continues in the next tile`() {
        val leg = router.legOn(twoTiles(secondOneway = 1), point(3922, 1010), point(4096 + 174, 2990), TravelMode.CAR)
        assertEquals(2_010 * 0.4222, leg.meters, 15.0)
    }

    @Test
    fun `opposite one way roads are not stitched across a border`() {
        val network = twoTiles(secondOneway = -1)
        assertNotEquals(network.componentAt(3922, 1010), network.componentAt(4096 + 174, 2990))
        try {
            router.legOn(network, point(3922, 1010), point(4096 + 174, 2990), TravelMode.CAR)
            fail("the second road runs the other way")
        } catch (expected: OfflineRoutingException) {
        }
    }

    // endregion

    // region Search

    @Test
    fun `a destination inside an isolated network is reached from the nearest connected road`() {
        // A fenced car park (40 pieces of aisle) 190 m from the through road.
        val aisles = (0..4).flatMap { i ->
            listOf(
                line("service", 2950 + i * 25, 2450, 2950 + i * 25, 2550),
                line("service", 2950, 2450 + i * 25, 3050, 2450 + i * 25),
            )
        }
        val network = graph(aisles + line("tertiary", 500, 2000, 3500, 2000))
        assertNotEquals(network.componentAt(3000, 2500), network.componentAt(1000, 2000))
        val leg = router.legOn(network, point(700, 2000), point(3000, 2500), TravelMode.CAR)
        assertEquals((2_300 + 500) * 0.4222, leg.meters, 10.0)
    }

    @Test
    fun `search does not stop on the first of several targets`() {
        val network = graph(
            listOf(
                line("motorway", 2000, 1500, 500, 500),
                line("motorway", 2000, 1500, 3500, 500),
            ),
        )
        fun node(x: Int, y: Int) = (0 until network.size).minByOrNull { network.point(it).distanceTo(point(x, y)) }!!
        val near = node(3500, 500)
        for (targets in listOf(
            linkedMapOf(node(500, 500) to 1.5, near to 0.0),
            linkedMapOf(near to 0.0, node(500, 500) to 1.5),
        )) {
            val path = network.shortestPath(mapOf(node(2000, 1500) to 0.0), targets, 110.0)!!
            assertEquals(near, path.nodes.last())
        }
    }

    @Test
    fun `stairs are closed to bikes and slow on foot`() {
        fun speed(mode: TravelMode, subclass: String?, designated: Boolean = false) = OfflineRoadProfile.speedKmh(
            mode, "path", ramp = false, footAllowed = true, bikeAllowed = true,
            subclass = subclass, bikeDesignated = designated,
        )
        for (closed in listOf("steps", "corridor", "platform")) assertNull(speed(TravelMode.BIKE, closed))
        assertEquals(5.0, speed(TravelMode.BIKE, "footway")!!, 0.0)
        assertEquals(14.0, speed(TravelMode.BIKE, "footway", designated = true)!!, 0.0)
        assertEquals(14.0, speed(TravelMode.BIKE, "cycleway")!!, 0.0)
        assertEquals(2.5, speed(TravelMode.FOOT, "steps")!!, 0.0)
        assertEquals(4.8, speed(TravelMode.FOOT, "footway")!!, 0.0)
    }

    // endregion

    // region Tiles

    private val tiles = List(40) { it to 0 }

    @Test
    fun `cached tiles are used first and only missing ones are downloaded`() = runBlocking {
        val requested = ConcurrentLinkedQueue<Int>()
        val router = OfflineRouter(
            fetchTile = { _, x, _ -> requested.add(x); ByteArray(0) },
            cachedTile = { _, x, _ -> if (x % 2 == 0) ByteArray(0) else null },
        )
        val loaded = router.loadTiles(tiles, OfflineRouter.NetworkBudget(60_000L))
        assertEquals(tiles.map { it.first }, loaded.map { it.x })
        assertEquals(tiles.map { it.first }.filter { it % 2 == 1 }, requested.sorted())
    }

    @Test
    fun `downloads stop after a few failures in a row`() = runBlocking {
        val attempts = AtomicInteger()
        val router = OfflineRouter(
            fetchTile = { _, _, _ -> attempts.incrementAndGet(); null },
            cachedTile = { _, x, _ -> if (x == 7) ByteArray(0) else null },
        )
        val budget = OfflineRouter.NetworkBudget(60_000L)
        assertEquals(listOf(7), router.loadTiles(tiles, budget).map { it.x })
        // Those already in flight when the limit is reached may still count.
        assertTrue(attempts.get() in OfflineRouter.MAX_NETWORK_FAILURES..OfflineRouter.MAX_NETWORK_FAILURES + 3)
        // The next leg of the same route does not try again.
        val before = attempts.get()
        router.loadTiles(tiles, budget)
        assertEquals(before, attempts.get())
    }

    @Test
    fun `a blocked download does not hold the route past the budget`() = runBlocking {
        val release = CountDownLatch(1)
        val router = OfflineRouter(
            fetchTile = { _, _, _ -> release.await(60, TimeUnit.SECONDS); null },
            cachedTile = { _, x, _ -> if (x < 3) ByteArray(0) else null },
        )
        try {
            val started = System.nanoTime()
            val loaded = router.loadTiles(tiles, OfflineRouter.NetworkBudget(100L))
            assertTrue((System.nanoTime() - started) / 1_000_000 < 10_000)
            assertEquals(1L, release.count) // returned while the requests were still blocked
            assertEquals(listOf(0, 1, 2), loaded.map { it.x })
        } finally {
            release.countDown()
        }
    }

    // endregion

    @Test
    fun `without a cache reader every tile goes through the only one given`() = runBlocking {
        val router = OfflineRouter(fetchTile = { _, x, _ -> if (x < 5) ByteArray(0) else null })
        val loaded = router.loadTiles(tiles, OfflineRouter.NetworkBudget(0L))
        assertEquals(listOf(0, 1, 2, 3, 4), loaded.map { it.x })
    }
}
