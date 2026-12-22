package com.vicemaps.vicenav.offline

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TileCacheTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var cache: TileCache

    @Before
    fun setUp() {
        cache = TileCache(folder.newFolder("cache"))
    }

    /** Creates a cached file directly, as older app versions left it. */
    private fun put(relativePath: String, size: Int = 10, modified: Long = System.currentTimeMillis()): File =
        File(cache.root, relativePath).apply {
            parentFile!!.mkdirs()
            writeBytes(ByteArray(size) { 1 })
            setLastModified(modified)
        }

    @Test
    fun `tile paths are split into version and position`() {
        assertEquals(TileRef("20261214_pt", TileKey(14, 8_500, 5_900)), TileRef.parse("planet/20261214_pt/14/8500/5900.pbf"))
        assertNull(TileRef.parse("fonts/Noto_Sans_Regular/0-255.pbf"))
        assertNull(TileRef.parse("planet.json"))
        assertNull(TileRef.parse("planet/v1/14/8500/tile123.tmp"))
    }

    @Test
    fun `a tile saved from an older planet version is still found`() {
        val old = put("planet/20261201_pt/14/1/2.pbf")

        assertNull(cache.current("/planet/20261214_pt/14/1/2.pbf"))
        assertEquals(old, cache.anyVersion("/planet/20261214_pt/14/1/2.pbf"))
        assertNull(cache.anyVersion("/planet/20261214_pt/14/1/3.pbf"))
    }

    @Test
    fun `a map still using the old version reads the newer copy`() {
        val new = put("planet/20261214_pt/14/1/2.pbf")

        assertEquals(new, cache.current("/planet/20261201_pt/14/1/2.pbf"))
    }

    @Test
    fun `empty files are not valid tiles`() {
        put("planet/20261214_pt/14/1/2.pbf", size = 0)

        assertNull(cache.anyVersion("/planet/20261214_pt/14/1/2.pbf"))
    }

    @Test
    fun `writing the new version replaces the old copy and leaves no temp file`() {
        val old = put("planet/20261201_pt/14/1/2.pbf")

        val written = cache.write("/planet/20261214_pt/14/1/2.pbf", byteArrayOf(1, 2, 3))

        assertArrayEquals(byteArrayOf(1, 2, 3), written.readBytes())
        assertFalse(old.exists())
        assertTrue(cache.root.walkTopDown().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `atomic write replaces an existing file`() {
        val target = put("planet.json", size = 100)

        TileCache.writeAtomically(target, "new".toByteArray())

        assertEquals("new", target.readText())
    }

    @Test
    fun `clearing keeps downloaded areas of any version, fonts and lists`() {
        val area = put("planet/20261201_pt/14/1/2.pbf")
        val browsed = put("planet/20261214_pt/14/9/9.pbf")
        val font = put("fonts/Noto_Sans_Regular/8192-8447.pbf")
        val tileJson = put("planet.json")
        val regions = put("regions.json")

        cache.trim(keep = setOf(TileKey(14, 1, 2)), maxTemporaryBytes = 0L)

        assertTrue(area.exists())
        assertFalse(browsed.exists())
        assertTrue(font.exists() && tileJson.exists() && regions.exists())
    }

    @Test
    fun `trim removes the least recently used browsing tiles first`() {
        val now = 1_800_000_000_000L
        val oldest = put("planet/v1/14/1/1.pbf", size = 100, modified = now - 3_000_000)
        val middle = put("planet/v1/14/1/2.pbf", size = 100, modified = now - 2_000_000)
        val newest = put("planet/v1/14/1/3.pbf", size = 100, modified = now - 1_000_000)

        cache.trim(keep = emptySet(), maxTemporaryBytes = 200L, nowMillis = now)

        assertFalse(oldest.exists())
        assertTrue(middle.exists() && newest.exists())
    }

    @Test
    fun `trim removes only abandoned temp files and superseded copies`() {
        val now = System.currentTimeMillis()
        val writing = put("planet/v2/14/1/tile1.tmp", modified = now - 1_000)
        val abandoned = put("planet/v2/14/1/tile2.tmp", modified = now - 3_600_000)
        val superseded = put("planet/v1/14/1/2.pbf")
        val current = put("planet/v2/14/1/2.pbf")

        cache.trim(keep = setOf(TileKey(14, 1, 2)), maxTemporaryBytes = 1_000_000L, nowMillis = now)

        assertTrue(writing.exists())
        assertFalse(abandoned.exists())
        assertFalse(superseded.exists())
        assertTrue(current.exists())
    }

    @Test
    fun `deleting an area leaves other tiles alone`() {
        val removed = put("planet/v1/14/1/2.pbf")
        val other = put("planet/v1/14/5/5.pbf")

        cache.delete(setOf(TileKey(14, 1, 2)))

        assertFalse(removed.exists())
        assertTrue(other.exists())
    }

    @Test
    fun `usage separates areas from browsing tiles`() {
        put("planet/v1/14/1/2.pbf", size = 100)
        put("planet/v1/14/9/9.pbf", size = 30)
        put("planet.json", size = 5)

        val info = cache.measure(keep = setOf(TileKey(14, 1, 2)))

        assertEquals(135L, info.totalBytes)
        assertEquals(30L, info.temporaryBytes)
    }

    @Test
    fun `long outages and empty glyphs ask for a style reload once`() {
        var now = 0L
        val tracker = OutageTracker { now }
        assertFalse(tracker.consume(30_000L))

        tracker.onUnserved(permanent = false)
        now = 10_000L
        assertFalse(tracker.consume(30_000L))

        tracker.onUnserved(permanent = false)
        now = 50_000L
        assertTrue(tracker.consume(30_000L))
        assertFalse(tracker.consume(30_000L))

        tracker.onUnserved(permanent = true)
        assertTrue(tracker.consume(30_000L))
    }
}
