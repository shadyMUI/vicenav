package com.vicemaps.vicenav.offline

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Position of a vector tile, independent of the planet version it was downloaded from. */
internal data class TileKey(val z: Int, val x: Int, val y: Int)

/** A cached tile file split into its planet [version] directory and its [key]. */
internal data class TileRef(val version: String, val key: TileKey) {
    companion object {
        /** Parses `planet/<version>/<z>/<x>/<y>.pbf`; `null` for fonts, TileJSON and other files. */
        fun parse(relativePath: String): TileRef? {
            val parts = relativePath.split('/')
            if (parts.size < 4 || parts.first() != PLANET_DIR || !parts.last().endsWith(TILE_SUFFIX)) return null
            val z = parts[parts.size - 3].toIntOrNull() ?: return null
            val x = parts[parts.size - 2].toIntOrNull() ?: return null
            val y = parts.last().removeSuffix(TILE_SUFFIX).toIntOrNull() ?: return null
            return TileRef(parts.subList(1, parts.size - 3).joinToString("/"), TileKey(z, x, y))
        }

        const val PLANET_DIR = "planet"
        const val TILE_SUFFIX = ".pbf"
    }
}

/** Disk usage of the map cache, shown in the offline maps screen. */
data class OfflineCacheInfo(
    /** Everything the map keeps on disk. */
    val totalBytes: Long,
    /** Tiles only seen while browsing: "Svuota cache" removes them, downloaded areas stay. */
    val temporaryBytes: Long,
    /** Free space left on the storage volume. */
    val freeBytes: Long,
)

/**
 * Tile files on disk under [root], stored as `planet/<version>/<z>/<x>/<y>.pbf`.
 *
 * A new planet version changes the path the map asks for, so lookups can fall back to the copy
 * of the same z/x/y saved from another version, and clean-ups compare z/x/y only.
 */
internal class TileCache(val root: File) {

    fun file(path: String): File = File(root, OfflineMapServer.cacheRelativePath(path))

    /** The cached file of [path], or the same tile from a newer planet version. */
    fun current(path: String): File? {
        val exact = file(path)
        if (exact.isUsable()) return exact.also(::touch)
        val requested = TileRef.parse(OfflineMapServer.cacheRelativePath(path)) ?: return null
        return copies(requested).firstOrNull { it.first > requested.version }?.second?.also(::touch)
    }

    /** Like [current], but also accepts an older planet version (used when the network fails). */
    fun anyVersion(path: String): File? {
        current(path)?.let { return it }
        val requested = TileRef.parse(OfflineMapServer.cacheRelativePath(path)) ?: return null
        return copies(requested).firstOrNull()?.second?.also(::touch)
    }

    /** Stores [path] atomically and drops the copies of the same tile from older versions. */
    fun write(path: String, bytes: ByteArray): File {
        val target = file(path)
        writeAtomically(target, bytes)
        TileRef.parse(OfflineMapServer.cacheRelativePath(path))?.let { written ->
            copies(written).filter { it.first < written.version }.forEach { it.second.delete() }
        }
        return target
    }

    /** Non-empty copies of a tile in the other version directories, newest version first. */
    private fun copies(ref: TileRef): List<Pair<String, File>> {
        val versions = File(root, TileRef.PLANET_DIR).list() ?: return emptyList()
        val tile = "${ref.key.z}/${ref.key.x}/${ref.key.y}${TileRef.TILE_SUFFIX}"
        return versions
            .filter { it != ref.version }
            .sortedDescending()
            .map { it to File(root, "${TileRef.PLANET_DIR}/$it/$tile") }
            .filter { it.second.isUsable() }
    }

    fun measure(keep: Set<TileKey>): OfflineCacheInfo {
        var total = 0L
        var temporary = 0L
        root.walkTopDown().filter { it.isFile }.forEach { file ->
            val size = file.length()
            total += size
            val ref = TileRef.parse(relativePath(file))
            if (ref != null && ref.key !in keep) temporary += size
        }
        return OfflineCacheInfo(totalBytes = total, temporaryBytes = temporary, freeBytes = root.usableSpace)
    }

    /**
     * Deletes the least recently used tiles outside [keep] until they take at most
     * [maxTemporaryBytes] (0 removes them all). Tiles in [keep], fonts, TileJSON and the region
     * list always stay; superseded copies of kept tiles and abandoned temp files are removed.
     */
    fun trim(keep: Set<TileKey>, maxTemporaryBytes: Long, nowMillis: Long = System.currentTimeMillis()) {
        val temporary = ArrayList<File>()
        val newestKept = HashMap<TileKey, Pair<String, File>>()
        root.walkTopDown().filter { it.isFile }.toList().forEach { file ->
            if (file.name.endsWith(TEMP_SUFFIX)) {
                // A recent temp file may belong to a fetch that is still writing it.
                if (nowMillis - file.lastModified() > STALE_TEMP_MILLIS) file.delete()
                return@forEach
            }
            val ref = TileRef.parse(relativePath(file)) ?: return@forEach
            if (ref.key !in keep) {
                temporary.add(file)
                return@forEach
            }
            if (!file.isUsable()) return@forEach
            val other = newestKept[ref.key]
            if (other == null || other.first < ref.version) {
                other?.second?.delete()
                newestKept[ref.key] = ref.version to file
            } else {
                file.delete()
            }
        }
        var total = temporary.sumOf { it.length() }
        val oldestFirst = temporary.map { it to it.lastModified() }.sortedBy { it.second }
        for ((file, _) in oldestFirst) {
            if (total <= maxTemporaryBytes) break
            val size = file.length()
            if (file.delete()) total -= size
        }
        deleteEmptyDirectories()
    }

    /** Deletes every copy of the tiles in [keys]. */
    fun delete(keys: Set<TileKey>) {
        root.walkTopDown().filter { it.isFile }.toList().forEach { file ->
            val ref = TileRef.parse(relativePath(file)) ?: return@forEach
            if (ref.key in keys) file.delete()
        }
        deleteEmptyDirectories()
    }

    private fun deleteEmptyDirectories() {
        // File.delete() refuses directories that still hold files.
        root.walkBottomUp().filter { it.isDirectory && it != root }.toList().forEach { it.delete() }
    }

    private fun relativePath(file: File): String = file.relativeTo(root).invariantSeparatorsPath

    /** Marks a tile as used for the LRU order, at most once a day to avoid needless writes. */
    private fun touch(file: File) {
        val now = System.currentTimeMillis()
        if (now - file.lastModified() > TOUCH_INTERVAL_MILLIS) file.setLastModified(now)
    }

    companion object {
        private const val TEMP_SUFFIX = ".tmp"
        private const val STALE_TEMP_MILLIS = 10 * 60_000L
        private const val TOUCH_INTERVAL_MILLIS = 24 * 60 * 60_000L

        private fun File.isUsable(): Boolean = isFile && length() > 0L

        /** Writes [target] through a temp file, so readers never see a partial file. */
        @Throws(IOException::class)
        fun writeAtomically(target: File, bytes: ByteArray) {
            val parent = target.parentFile ?: throw IOException("No parent directory for $target")
            parent.mkdirs()
            val temp = try {
                File.createTempFile("tile", TEMP_SUFFIX, parent)
            } catch (_: IOException) {
                // A clean-up may have just removed the empty directory.
                parent.mkdirs()
                File.createTempFile("tile", TEMP_SUFFIX, parent)
            }
            try {
                temp.writeBytes(bytes)
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } finally {
                temp.delete()
            }
        }
    }
}

/**
 * Remembers whether the map asked for something the proxy could not serve, so the style can be
 * reloaded once the connection is back (MapLibre only retries with a growing delay).
 */
internal class OutageTracker(private val nowMillis: () -> Long) {
    private var since: Long? = null
    private var needsReload = false

    /** [permanent]: MapLibre will not ask again by itself (an empty glyph range was served). */
    @Synchronized
    fun onUnserved(permanent: Boolean) {
        if (since == null) since = nowMillis()
        if (permanent) needsReload = true
    }

    /** Call when the network is back: true when the style must be reloaded. Resets the state. */
    @Synchronized
    fun consume(minOutageMillis: Long): Boolean {
        val start = since ?: return false
        val reload = needsReload || nowMillis() - start >= minOutageMillis
        since = null
        needsReload = false
        return reload
    }
}
