package com.vicemaps.vicenav.offline

import com.vicemaps.vicenav.core.model.GeoPoint
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OfflineMapDownloaderTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val turin = GeoPoint(45.07, 7.68)

    private fun region(id: String, center: GeoPoint, radiusKm: Double, missing: Int = 0) =
        OfflineRegion(id, center.lat, center.lon, radiusKm, 10, 1_000L, 1L, missing)

    @Test
    fun `area covers every zoom of the tile source and nothing above it`() {
        val zooms = OfflineMapDownloader.tileKeys(turin, 3.0).map { it.z }.toSet()

        assertEquals((0..14).toSet(), zooms)
    }

    @Test
    fun `glyphs include accented letters and typographic punctuation`() {
        assertTrue("/fonts/Noto%20Sans%20Regular/8192-8447.pbf" in OfflineMapDownloader.FONTS)
        assertTrue("/fonts/Noto%20Sans%20Bold/256-511.pbf" in OfflineMapDownloader.FONTS)
    }

    @Test
    fun `tiles of the remaining areas stay protected`() {
        val near = region("a", turin, 2.0)
        val overlapping = region("b", GeoPoint(45.08, 7.69), 2.0)

        val removable = OfflineMapDownloader.protectedTiles(listOf(near)) -
            OfflineMapDownloader.protectedTiles(listOf(overlapping))

        assertTrue(removable.isNotEmpty())
        assertEquals(OfflineMapDownloader.tileKeys(turin, 2.0).toSet(), OfflineMapDownloader.protectedTiles(listOf(near)))
        assertTrue(
            OfflineMapDownloader.protectedTiles(listOf(near, overlapping))
                .containsAll(OfflineMapDownloader.tileKeys(turin, 2.0) + OfflineMapDownloader.tileKeys(GeoPoint(45.08, 7.69), 2.0)),
        )
        assertTrue(removable.none { it in OfflineMapDownloader.tileKeys(GeoPoint(45.08, 7.69), 2.0) })
        assertTrue(TileKey(0, 0, 0) !in removable)
    }

    @Test
    fun `failed tiles are tried again and only stored ones count as done`() = runBlocking {
        val attempts = HashMap<String, Int>()
        val progress = ArrayList<Int>()

        val missing = OfflineMapDownloader.fetchAll(
            paths = listOf("a", "b", "c"),
            failurePauseMillis = 0L,
            fetch = { path ->
                val attempt = attempts.merge(path, 1, Int::plus)
                if (path == "b" && attempt == 1) FetchResult.FAILED else FetchResult.CACHED
            },
            onDone = { progress.add(it) },
        )

        assertTrue(missing.isEmpty())
        assertEquals(mapOf("a" to 1, "b" to 2, "c" to 1), attempts.toMap())
        assertEquals(listOf(1, 2, 3), progress)
    }

    @Test
    fun `a lost connection stops the download and reports what is missing`() = runBlocking {
        val paths = (1..100).map { "$it" }
        var requests = 0

        val missing = OfflineMapDownloader.fetchAll(
            paths = paths,
            failurePauseMillis = 0L,
            fetch = { path ->
                requests++
                if (path.toInt() <= 20) FetchResult.CACHED else FetchResult.FAILED
            },
            onDone = {},
        )

        assertEquals(paths.drop(20), missing)
        assertEquals(25, requests)
    }

    @Test
    fun `tiles that do not exist upstream do not fail the download`() = runBlocking {
        val missing = OfflineMapDownloader.fetchAll(
            paths = listOf("sea", "land"),
            failurePauseMillis = 0L,
            fetch = { if (it == "sea") FetchResult.ABSENT else FetchResult.CACHED },
            onDone = {},
        )

        assertTrue(missing.isEmpty())
    }

    @Test
    fun `space is required only for missing files`() {
        assertEquals(0L, OfflineMapDownloader.requiredBytes(0))
        assertTrue(OfflineMapDownloader.requiredBytes(200) > OfflineMapDownloader.requiredBytes(100))
    }

    @Test
    fun `region lists of older versions load as complete areas`() {
        val file = folder.newFile("regions.json")
        file.writeText("""[{"id":"x","lat":45.0,"lon":7.6,"radiusKm":3.0,"tiles":93,"bytes":123456,"createdAt":1}]""")

        val loaded = OfflineRegionStore.read(file)!!.single()

        assertEquals("x", loaded.id)
        assertTrue(loaded.isComplete)
    }

    @Test
    fun `partial areas survive a save and an unreadable list is not taken as empty`() {
        val file = File(folder.root, "regions.json")
        assertEquals(emptyList<OfflineRegion>(), OfflineRegionStore.read(file))

        OfflineRegionStore.write(file, listOf(region("a", turin, 3.0, missing = 7)))
        val loaded = OfflineRegionStore.read(file)!!.single()
        assertEquals(7, loaded.missingTiles)
        assertFalse(loaded.isComplete)

        file.writeText("[{\"id\":\"a\",")
        assertNull(OfflineRegionStore.read(file))
    }
}
