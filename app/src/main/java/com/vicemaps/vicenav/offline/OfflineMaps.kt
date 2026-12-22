package com.vicemaps.vicenav.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.i18n.L10n
import com.vicemaps.vicenav.net.ViceHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/** Outcome of asking the tile server for one file. */
internal enum class FetchResult {
    /** Stored on disk. */
    CACHED,

    /** The server says it does not exist (open sea, unknown glyph range): asking again is useless. */
    ABSENT,

    /** No network, timeout, server or disk error: worth retrying. */
    FAILED,
}

/** [file] is the copy to serve, `null` when there is none. */
internal class TileAnswer(val result: FetchResult, val file: File?)

/**
 * Tiny loopback HTTP proxy in front of the OpenFreeMap tile/font servers.
 *
 * The map always loads its tiles and glyphs from http://127.0.0.1:<port>/...: every request is
 * served from the on-disk cache when present, otherwise fetched online and cached. The offline
 * download screen only has to pre-fill that cache for a bounding box, and the same map then works
 * with no network inside the downloaded area (tiles include the POI layer).
 *
 * Tiles are stored under the planet version they come from. When the current version of a tile
 * is missing and cannot be fetched, the copy saved from another version is served instead.
 */
object OfflineMapServer {
    private const val REMOTE = "https://tiles.openfreemap.org"
    private const val CACHE_DIR_NAME = "offline_map_cache"
    private const val TILE_JSON_PATH = "/planet"
    private const val TILE_JSON_FILE = "planet.json"
    /** Only its z/x/y matters: used to look up cached tiles when no TileJSON was ever saved. */
    private const val UNKNOWN_VERSION_TEMPLATE = "/planet/0/{z}/{x}/{y}.pbf"
    private const val MAX_CLIENT_THREADS = 24
    private const val MAX_QUEUED_CLIENTS = 256
    private const val MAX_LINE_LENGTH = 8 * 1024
    private const val MAX_HEADERS = 100
    private const val ACCEPT_RETRY_MILLIS = 200L
    private const val STARTUP_TRIM_DELAY_MILLIS = 20_000L
    private const val TRIM_EVERY_BYTES = 20_000_000L
    private const val TILE_JSON_RETRY_NANOS = 60_000_000_000L
    /** Shorter outages are covered by MapLibre's own retries. */
    private const val LONG_OUTAGE_MILLIS = 30_000L
    private val json = Json { ignoreUnknownKeys = true }

    /** Owns the fetches, so a cancelled caller neither waits for them nor wastes them. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = ConcurrentHashMap<String, Deferred<TileAnswer>>()
    private val bytesSinceTrim = AtomicLong()
    private val outage = OutageTracker { System.nanoTime() / 1_000_000L }

    @Volatile private var sessionTemplate: String? = null
    @Volatile private var lastTileJsonAttemptNanos: Long? = null

    private val clientPool: ThreadPoolExecutor by lazy {
        ThreadPoolExecutor(
            MAX_CLIENT_THREADS,
            MAX_CLIENT_THREADS,
            30L,
            TimeUnit.SECONDS,
            ArrayBlockingQueue<Runnable>(MAX_QUEUED_CLIENTS),
            ThreadFactory { task ->
                Thread(task).apply {
                    isDaemon = true
                    name = "vicenav-offline-client"
                }
            },
        ).apply { allowCoreThreadTimeOut(true) }
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("User-Agent", ViceHttp.USER_AGENT).build())
            }
            .build()
    }

    @Volatile private var port: Int = 0
    @Volatile private var serverSocket: ServerSocket? = null

    @Synchronized
    fun ensureStarted(context: Context): Int {
        if (port != 0) return port
        val app = context.applicationContext
        val socket = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        serverSocket = socket
        port = socket.localPort
        Thread {
            while (!socket.isClosed) {
                val clientSocket = try {
                    socket.accept()
                } catch (_: Exception) {
                    // Temporary failure such as too many open files: the loaded style points to
                    // this port, so keep serving it.
                    if (!socket.isClosed) Thread.sleep(ACCEPT_RETRY_MILLIS)
                    continue
                }
                try {
                    clientPool.execute {
                        runCatching { handleConnection(app, clientSocket) }
                        runCatching { clientSocket.close() }
                    }
                } catch (_: RejectedExecutionException) {
                    runCatching { clientSocket.close() }
                }
            }
        }.apply {
            isDaemon = true
            name = "vicenav-offline-server"
        }.start()
        scope.launch {
            delay(STARTUP_TRIM_DELAY_MILLIS)
            OfflineMapDownloader.trimCache(app)
        }
        return port
    }

    /** Rewrites OpenFreeMap URLs in a MapLibre style so tiles/fonts pass through the proxy. */
    fun rewriteStyle(context: Context, styleJson: String): String {
        val localPort = ensureStarted(context)
        return styleJson.replace(REMOTE, "http://127.0.0.1:$localPort")
    }

    fun cacheDir(context: Context): File =
        File(context.applicationContext.filesDir, CACHE_DIR_NAME).apply { mkdirs() }

    internal fun cacheRelativePath(path: String): String =
        path.trimStart('/')
            .replace("%20", "_")
            .replace("..", "_")
            .replace("//", "/")

    internal fun cache(context: Context): TileCache = TileCache(cacheDir(context))

    /**
     * True when the network is back after the map asked for tiles or glyphs that could not be
     * served, so the style must be loaded again to fill the holes. Resets the outage.
     */
    fun consumeOutage(): Boolean = outage.consume(LONG_OUTAGE_MILLIS)

    internal fun hasNetwork(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** Fetches (or reads from cache) the remote `/planet` TileJSON document. */
    fun loadTileJson(context: Context, refresh: Boolean = false): String? {
        val file = cache(context).file(TILE_JSON_FILE)
        if ((refresh || !file.exists() || file.length() == 0L) && hasNetwork(context)) fetchTileJson(context)
        return if (file.exists() && file.length() > 0L) {
            runCatching { file.readText() }.getOrNull()
        } else {
            null
        }
    }

    /**
     * Returns the remote tile path template, e.g. `/planet/<version>/{z}/{x}/{y}.pbf`. With
     * [refresh] false the saved TileJSON is used and the network is asked only without one.
     */
    fun tilePathTemplate(context: Context, refresh: Boolean = true): String? =
        loadTileJson(context, refresh)?.let(::templateFromTileJson)

    internal fun templateFromTileJson(raw: String): String? = runCatching {
        json.parseToJsonElement(raw).jsonObject["tiles"]
            ?.jsonArray?.firstOrNull()
            ?.jsonPrimitive?.content
            ?.let(::tilePathFromUrl)
    }.getOrNull()

    private fun fetchTileJson(context: Context): TileAnswer {
        val (result, bytes) = fetch(TILE_JSON_PATH)
        // An unusable document must not replace the saved one.
        if (bytes == null || templateFromTileJson(String(bytes)) == null) {
            return TileAnswer(if (result == FetchResult.CACHED) FetchResult.FAILED else result, null)
        }
        return runCatching { TileAnswer(FetchResult.CACHED, cache(context).write(TILE_JSON_FILE, bytes)) }
            .getOrElse { TileAnswer(FetchResult.FAILED, null) }
    }

    /**
     * Bytes of a map tile, from the cache or the network; `null` when there is none. With
     * [cacheOnly] the network is never used. Cancelling the caller returns at once while a
     * download in progress still completes and fills the cache.
     */
    suspend fun readTile(context: Context, z: Int, x: Int, y: Int, cacheOnly: Boolean = false): ByteArray? =
        withContext(Dispatchers.IO) {
            val app = context.applicationContext
            val path = mapTemplate(app, cacheOnly)
                .replace("{z}", "$z")
                .replace("{x}", "$x")
                .replace("{y}", "$y")
            val file = if (cacheOnly) cache(app).anyVersion(path) else resolveShared(app, path).file
            file?.let { runCatching { it.readBytes() }.getOrNull() }?.takeIf { it.isNotEmpty() }
        }

    /** Tile template of this session: refreshed online once, the saved one until that succeeds. */
    private suspend fun mapTemplate(context: Context, cacheOnly: Boolean): String {
        sessionTemplate?.let { return it }
        val lastAttempt = lastTileJsonAttemptNanos
        val now = System.nanoTime()
        val mayRefresh = lastAttempt == null || now - lastAttempt > TILE_JSON_RETRY_NANOS ||
            inFlight.containsKey(TILE_JSON_PATH)
        val refreshed = if (!cacheOnly && mayRefresh && hasNetwork(context)) {
            lastTileJsonAttemptNanos = now
            shared(TILE_JSON_PATH) { fetchTileJson(context) }.result == FetchResult.CACHED
        } else {
            false
        }
        val saved = runCatching { cache(context).file(TILE_JSON_FILE).readText() }.getOrNull()
            ?.let(::templateFromTileJson)
        if (refreshed && saved != null) sessionTemplate = saved
        return saved ?: UNKNOWN_VERSION_TEMPLATE
    }

    /** [resolve] merged with an identical request already in progress. */
    internal suspend fun resolveShared(context: Context, path: String): TileAnswer {
        // Cached files need no coroutine of their own.
        cache(context).current(path)?.let { return TileAnswer(FetchResult.CACHED, it) }
        return shared(path) { resolve(context, path) }
    }

    private suspend fun shared(key: String, block: () -> TileAnswer): TileAnswer {
        val task = inFlight.computeIfAbsent(key) { scope.async { block() } }
        task.invokeOnCompletion { inFlight.remove(key, task) }
        return task.await()
    }

    /**
     * Finds [path] on disk or online. The copy from an older planet version is used only when
     * the current one cannot be fetched.
     */
    private fun resolve(context: Context, path: String): TileAnswer {
        val cache = cache(context)
        cache.current(path)?.let { return TileAnswer(FetchResult.CACHED, it) }
        val result = if (hasNetwork(context)) fetchToCache(context, path) else FetchResult.FAILED
        val file = cache.anyVersion(path)
        return TileAnswer(if (file != null) FetchResult.CACHED else result, file)
    }

    /**
     * Server path of a TileJSON tile URL, the same path the map requests through this proxy
     * (`https://tiles.openfreemap.org/planet/<v>/{z}/{x}/{y}.pbf` → `/planet/<v>/{z}/{x}/{y}.pbf`),
     * so downloaded tiles land where the map reads them.
     */
    internal fun tilePathFromUrl(url: String): String {
        val path = if (url.startsWith(REMOTE)) {
            url.removePrefix(REMOTE)
        } else if (url.contains("://")) {
            "/" + url.substringAfter("://").substringAfter('/')
        } else {
            url
        }.let { if (it.startsWith("/")) it else "/$it" }
        return if (path.startsWith("/planet/")) path else "/planet$path"
    }

    /** Downloads [path] into the disk cache (no-op when already cached). */
    fun downloadToCache(context: Context, path: String): Boolean {
        val file = cache(context).file(path)
        if (file.exists() && file.length() > 0L) return true
        if (!hasNetwork(context)) return false
        return fetchToCache(context, path) == FetchResult.CACHED
    }

    private fun fetchToCache(context: Context, path: String): FetchResult {
        val (result, bytes) = fetch(path)
        if (bytes == null) return result
        // A failed write (disk full) is retried later like a failed download.
        runCatching { cache(context).write(path, bytes) }.onFailure { return FetchResult.FAILED }
        if (bytesSinceTrim.addAndGet(bytes.size.toLong()) >= TRIM_EVERY_BYTES) {
            bytesSinceTrim.set(0L)
            scope.launch { OfflineMapDownloader.trimCache(context) }
        }
        return FetchResult.CACHED
    }

    /** The body is returned only with [FetchResult.CACHED]. */
    private fun fetch(path: String): Pair<FetchResult, ByteArray?> = try {
        client.newCall(Request.Builder().url(REMOTE + path).get().build()).execute().use { response ->
            val bytes = if (response.isSuccessful) response.body?.bytes() ?: ByteArray(0) else ByteArray(0)
            val result = classifyResponse(response.code, bytes.size)
            result to bytes.takeIf { result == FetchResult.CACHED }
        }
    } catch (_: Exception) {
        FetchResult.FAILED to null
    }

    internal fun classifyResponse(code: Int, bodySize: Int): FetchResult = when {
        code == 404 || code == 204 -> FetchResult.ABSENT
        code in 200..299 -> if (bodySize > 0) FetchResult.CACHED else FetchResult.ABSENT
        else -> FetchResult.FAILED
    }

    private fun handleConnection(context: Context, socket: Socket) {
        socket.soTimeout = 10_000
        val input = socket.getInputStream()
        val output = socket.getOutputStream()
        val requestLine = readLine(input) ?: return
        for (index in 0..MAX_HEADERS) {
            val header = readLine(input) ?: break
            if (header.isEmpty()) break
            if (index == MAX_HEADERS) return
        }
        val parts = requestLine.split(" ")
        if (parts.size < 2) return
        val path = parts[1].substringBefore('?')
        when {
            path == "/planet" -> serveTileJson(context, output)
            path.startsWith("/planet/") || path.startsWith("/fonts/") -> serveAsset(context, path, output)
            else -> respond(output, 404, "text/plain", ByteArray(0))
        }
    }

    private fun serveTileJson(context: Context, output: OutputStream) {
        val raw = loadTileJson(context) ?: run {
            // 503, unlike 404, makes MapLibre ask again later.
            outage.onUnserved(permanent = false)
            respond(output, 503, "text/plain", ByteArray(0))
            return
        }
        val rewritten = raw.replace(REMOTE, "http://127.0.0.1:$port")
        respond(output, 200, "application/json", rewritten.toByteArray())
    }

    private fun serveAsset(context: Context, path: String, output: OutputStream) {
        val isFont = path.startsWith("/fonts/")
        var answer = resolve(context, path)
        // One more try for glyphs: the fallback below lasts until the style is reloaded.
        if (isFont && answer.result == FetchResult.FAILED && hasNetwork(context)) answer = resolve(context, path)
        val bytes = answer.file?.let { runCatching { it.readBytes() }.getOrNull() }?.takeIf { it.isNotEmpty() }
        when {
            bytes != null -> respond(output, 200, "application/x-protobuf", bytes)
            isFont -> {
                // A pending glyph range blocks the whole tile: an empty one only hides its characters.
                if (answer.result != FetchResult.ABSENT) outage.onUnserved(permanent = true)
                respond(output, 200, "application/x-protobuf", ByteArray(0), noStore = true)
            }
            answer.result == FetchResult.ABSENT -> respond(output, 404, "text/plain", ByteArray(0))
            else -> {
                outage.onUnserved(permanent = false)
                respond(output, 503, "text/plain", ByteArray(0))
            }
        }
    }

    private fun respond(
        output: OutputStream,
        code: Int,
        contentType: String,
        body: ByteArray,
        noStore: Boolean = false,
    ) {
        val reason = when (code) {
            200 -> "OK"
            404 -> "Not Found"
            else -> "Service Unavailable"
        }
        val header = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${body.size}\r\n" +
            (if (noStore) "Cache-Control: no-store\r\n" else "") +
            "Connection: close\r\n" +
            "\r\n"
        output.write(header.toByteArray())
        if (body.isNotEmpty()) output.write(body)
        output.flush()
    }

    /** One request line, or `null` at the end of the stream or when it is unreasonably long. */
    internal fun readLine(input: InputStream): String? {
        val builder = StringBuilder()
        var byte = input.read()
        if (byte == -1) return null
        while (byte != -1 && byte != '\n'.code) {
            if (builder.length >= MAX_LINE_LENGTH) return null
            if (byte != '\r'.code) builder.append(byte.toChar())
            byte = input.read()
        }
        return builder.toString()
    }
}

/** A downloaded area listed in the offline maps screen. */
@Serializable
data class OfflineRegion(
    val id: String,
    val lat: Double,
    val lon: Double,
    val radiusKm: Double,
    val tiles: Int,
    val bytes: Long,
    val createdAt: Long,
    /** Files still to download: above 0 the area is partial and can be resumed. */
    val missingTiles: Int = 0,
) {
    val isComplete: Boolean get() = missingTiles <= 0
}

/** JSON-file persistence for the list of downloaded areas. Blocking: call it off the main thread. */
object OfflineRegionStore {
    private const val FILE_NAME = "regions.json"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun file(context: Context): File = File(OfflineMapServer.cacheDir(context), FILE_NAME)

    fun load(context: Context): List<OfflineRegion> = loadOrNull(context).orEmpty()

    /** `null` when the list exists but cannot be read: clean-ups must not delete tiles then. */
    internal fun loadOrNull(context: Context): List<OfflineRegion>? = read(file(context))

    internal fun read(target: File): List<OfflineRegion>? {
        if (!target.exists()) return emptyList()
        return runCatching {
            json.decodeFromString<List<OfflineRegion>>(target.readText())
        }.getOrNull()
    }

    internal fun write(target: File, regions: List<OfflineRegion>) =
        TileCache.writeAtomically(target, json.encodeToString(regions).toByteArray())

    @Synchronized
    fun save(context: Context, regions: List<OfflineRegion>) = write(file(context), regions)

    @Synchronized
    fun add(context: Context, region: OfflineRegion): List<OfflineRegion> {
        val updated = listOf(region) + load(context).filterNot { it.id == region.id }
        save(context, updated)
        return updated
    }

    @Synchronized
    fun remove(context: Context, id: String): List<OfflineRegion> {
        val updated = load(context).filterNot { it.id == id }
        save(context, updated)
        return updated
    }
}

/** Not enough free storage for the area. */
class NotEnoughSpaceException(val requiredBytes: Long, val availableBytes: Long) :
    IOException("Need $requiredBytes bytes, $availableBytes available")

/** Some tiles could not be downloaded; [region] is the partial area kept on disk, if any. */
class IncompleteDownloadException(val region: OfflineRegion?) : IOException("Incomplete area download")

/**
 * Pre-fetches vector tiles (with the POI layer), glyphs and TileJSON for a circular area around
 * [center]. Tile zooms 0..14 (the last one of the source; the map overzooms it) cover the whole
 * route overview down to street/POI level.
 *
 * The area is listed as soon as its download starts and keeps what was fetched if it stops, so
 * [resume] only asks for the missing tiles.
 */
object OfflineMapDownloader {
    const val MIN_RADIUS_KM = 1f
    const val MAX_RADIUS_KM = 10f
    const val MIN_ZOOM = 0
    const val MAX_ZOOM = 14

    /** Limit for tiles seen while browsing, on top of the downloaded areas. */
    const val MAX_TEMPORARY_BYTES = 300_000_000L
    private const val APPROX_BYTES_PER_TILE = 140_000L
    private const val SPACE_RESERVE_BYTES = 50_000_000L
    private const val DISK_FULL_BYTES = 5_000_000L
    private const val DOWNLOAD_PASSES = 3
    private const val MAX_CONSECUTIVE_FAILURES = 5
    private const val FAILURE_PAUSE_MILLIS = 1_500L

    /** Latin, Greek and Cyrillic names plus typographic punctuation such as the curly apostrophe. */
    private val FONT_RANGES = listOf("0-255", "256-511", "512-767", "768-1023", "1024-1279", "7680-7935", "8192-8447")
    internal val FONTS = listOf("Noto%20Sans%20Regular", "Noto%20Sans%20Bold").flatMap { font ->
        FONT_RANGES.map { range -> "/fonts/$font/$range.pbf" }
    }

    /** Held while an area is downloaded or tiles are deleted, so clean-ups never hit a download. */
    private val cacheMutex = Mutex()

    internal fun tileKeys(center: GeoPoint, radiusKm: Double): List<TileKey> {
        val dLat = radiusKm / 111.32
        val dLon = radiusKm / (111.32 * cos(Math.toRadians(center.lat)).coerceAtLeast(0.1))
        val north = (center.lat + dLat).coerceAtMost(85.0511)
        val south = (center.lat - dLat).coerceAtLeast(-85.0511)
        val west = center.lon - dLon
        val east = center.lon + dLon
        val tiles = ArrayList<TileKey>()
        for (z in MIN_ZOOM..MAX_ZOOM) {
            val minX = lonToTileX(west, z)
            val maxX = lonToTileX(east, z)
            val minY = latToTileY(north, z)
            val maxY = latToTileY(south, z)
            for (x in minX..maxX) {
                for (y in minY..maxY) {
                    tiles.add(TileKey(z, x, y))
                }
            }
        }
        return tiles
    }

    /** Tiles that belong to at least one of [regions]. */
    internal fun protectedTiles(regions: List<OfflineRegion>): Set<TileKey> =
        regions.flatMapTo(HashSet()) { tileKeys(GeoPoint(it.lat, it.lon), it.radiusKm) }

    fun estimateTileCount(center: GeoPoint, radiusKm: Double): Int =
        tileKeys(center, radiusKm).size + FONTS.size

    private fun tilePaths(center: GeoPoint, radiusKm: Double, template: String): List<String> =
        tileKeys(center, radiusKm).map { tile ->
            template
                .replace("{z}", tile.z.toString())
                .replace("{x}", tile.x.toString())
                .replace("{y}", tile.y.toString())
        }

    /** Deletes cached tiles that are not part of [regions] or of any saved area. */
    suspend fun pruneCache(context: Context, regions: List<OfflineRegion>) = withContext(Dispatchers.IO) {
        cacheMutex.withLock {
            val saved = OfflineRegionStore.loadOrNull(context) ?: return@withLock
            OfflineMapServer.cache(context).trim(protectedTiles(regions + saved), maxTemporaryBytes = 0L)
        }
    }

    /** Keeps the browsing cache under [MAX_TEMPORARY_BYTES]. Skipped while an area is downloading. */
    internal suspend fun trimCache(context: Context) = withContext(Dispatchers.IO) {
        if (!cacheMutex.tryLock()) return@withContext
        try {
            val saved = OfflineRegionStore.loadOrNull(context) ?: return@withContext
            OfflineMapServer.cache(context).trim(protectedTiles(saved), MAX_TEMPORARY_BYTES)
        } finally {
            cacheMutex.unlock()
        }
    }

    /** Disk usage of the map, for the offline maps screen. */
    suspend fun cacheInfo(context: Context): OfflineCacheInfo = withContext(Dispatchers.IO) {
        OfflineMapServer.cache(context).measure(protectedTiles(OfflineRegionStore.load(context)))
    }

    /** "SVUOTA CACHE": removes every tile outside the downloaded areas. */
    suspend fun clearCache(context: Context): OfflineCacheInfo {
        pruneCache(context, emptyList())
        return cacheInfo(context)
    }

    /** Removes an area and the tiles that no other area uses. Returns the remaining areas. */
    suspend fun deleteRegion(context: Context, id: String): List<OfflineRegion> = withContext(Dispatchers.IO) {
        cacheMutex.withLock {
            val regions = OfflineRegionStore.load(context)
            val (removed, remaining) = regions.partition { it.id == id }
            // With a full disk the list may only be writable after the tiles are gone.
            val saved = runCatching { OfflineRegionStore.save(context, remaining) }.isSuccess
            OfflineMapServer.cache(context).delete(protectedTiles(removed) - protectedTiles(remaining))
            if (!saved) runCatching { OfflineRegionStore.save(context, remaining) }
            remaining
        }
    }

    fun estimateBytes(center: GeoPoint, radiusKm: Double): Long =
        estimateTileCount(center, radiusKm) * APPROX_BYTES_PER_TILE

    /** Free space needed to download [missingFiles], with a margin for the rest of the phone. */
    internal fun requiredBytes(missingFiles: Int): Long =
        if (missingFiles <= 0) 0L else missingFiles * APPROX_BYTES_PER_TILE + SPACE_RESERVE_BYTES

    /** Text for the user about a failed [download], in the active language. */
    fun errorMessage(error: Throwable): String = when {
        error is NotEnoughSpaceException -> L10n.f(
            "Spazio insufficiente: servono circa {0} MB, liberi {1} MB.",
            error.requiredBytes / 1_000_000L,
            error.availableBytes / 1_000_000L,
        )
        error is IncompleteDownloadException && error.region != null ->
            L10n.t("Download interrotto: l'area è salvata in parte. Premi RIPRENDI per completarla.")
        else -> L10n.t("Download non riuscito. Controlla la connessione.")
    }

    /** Downloads what is missing of a partial [region]. Same errors as [download]. */
    suspend fun resume(
        context: Context,
        region: OfflineRegion,
        onProgress: (downloaded: Int, total: Int) -> Unit,
    ): OfflineRegion =
        download(context, GeoPoint(region.lat, region.lon), region.radiusKm, resumeId = region.id, onProgress = onProgress)

    /**
     * Downloads the area, skipping the tiles already on disk. Throws [NotEnoughSpaceException]
     * or [IncompleteDownloadException]; a partial area, also after a cancellation, stays listed
     * with [OfflineRegion.missingTiles] above 0. [resumeId] continues that area.
     */
    suspend fun download(
        context: Context,
        center: GeoPoint,
        radiusKm: Double,
        resumeId: String? = null,
        onProgress: (downloaded: Int, total: Int) -> Unit,
    ): OfflineRegion = withContext(Dispatchers.IO) {
        cacheMutex.withLock {
            val app = context.applicationContext
            OfflineMapServer.ensureStarted(app)
            if (!OfflineMapServer.hasNetwork(app)) throw IncompleteDownloadException(null)
            val template = OfflineMapServer.tilePathTemplate(app)
                ?: throw IllegalStateException("Tile non disponibili")
            val cache = OfflineMapServer.cache(app)
            val clampedRadius = radiusKm.coerceIn(MIN_RADIUS_KM.toDouble(), MAX_RADIUS_KM.toDouble())
            val tiles = tilePaths(center, clampedRadius, template)
            val paths = tiles + FONTS
            val toFetch = paths.count { cache.current(it) == null }
            val required = requiredBytes(toFetch)
            val available = cache.root.usableSpace
            if (required > available) throw NotEnoughSpaceException(required, available)

            val previous = resumeId?.let { id -> OfflineRegionStore.load(app).firstOrNull { it.id == id } }
            // Listed before the first tile, so clean-ups protect it even if the app is killed.
            val pending = OfflineRegion(
                id = resumeId ?: UUID.randomUUID().toString(),
                lat = center.lat,
                lon = center.lon,
                radiusKm = clampedRadius,
                tiles = previous?.tiles ?: 0,
                bytes = previous?.bytes ?: 0L,
                createdAt = previous?.createdAt ?: System.currentTimeMillis(),
                missingTiles = toFetch,
            )
            OfflineRegionStore.add(app, pending)

            val total = paths.size
            val absent = HashSet<String>()
            var region = pending
            onProgress(0, total)
            try {
                fetchAll(
                    paths = paths,
                    fetch = { path ->
                        val result = OfflineMapServer.resolveShared(app, path).result
                        if (result == FetchResult.ABSENT) absent.add(path)
                        result
                    },
                    onDone = { done -> if (done % 4 == 0 || done == total) onProgress(done, total) },
                )
            } finally {
                // Also after a cancellation: record what is really on disk.
                val files = paths.associateWith { cache.anyVersion(it) }
                region = pending.copy(
                    tiles = tiles.count { files[it] != null },
                    bytes = files.values.sumOf { it?.length() ?: 0L },
                    missingTiles = paths.count { files[it] == null && it !in absent },
                )
                runCatching {
                    if (region.tiles == 0 && previous == null) {
                        OfflineRegionStore.remove(app, region.id)
                    } else {
                        OfflineRegionStore.add(app, region)
                    }
                }
            }
            if (!region.isComplete) {
                val free = cache.root.usableSpace
                if (free < DISK_FULL_BYTES) throw NotEnoughSpaceException(requiredBytes(region.missingTiles), free)
                throw IncompleteDownloadException(region.takeIf { it.tiles > 0 })
            }
            region
        }
    }

    /**
     * Fetches [paths] in order, then tries the failed ones again. Gives up early after
     * [maxConsecutiveFailures], as the connection is gone. Returns the paths still missing.
     */
    internal suspend fun fetchAll(
        paths: List<String>,
        passes: Int = DOWNLOAD_PASSES,
        maxConsecutiveFailures: Int = MAX_CONSECUTIVE_FAILURES,
        failurePauseMillis: Long = FAILURE_PAUSE_MILLIS,
        fetch: suspend (String) -> FetchResult,
        onDone: (done: Int) -> Unit,
    ): List<String> {
        var remaining = paths
        var done = 0
        repeat(passes) {
            val failed = ArrayList<String>()
            var consecutiveFailures = 0
            for ((index, path) in remaining.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (fetch(path) != FetchResult.FAILED) {
                    consecutiveFailures = 0
                    done++
                    onDone(done)
                    continue
                }
                failed.add(path)
                consecutiveFailures++
                if (consecutiveFailures >= maxConsecutiveFailures) return failed + remaining.drop(index + 1)
                delay(failurePauseMillis)
            }
            if (failed.isEmpty()) return emptyList()
            remaining = failed
        }
        return remaining
    }

    private fun lonToTileX(lon: Double, z: Int): Int {
        val n = 1 shl z
        val x = floor((lon + 180.0) / 360.0 * n).toInt()
        return x.coerceIn(0, n - 1)
    }

    private fun latToTileY(lat: Double, z: Int): Int {
        val n = 1 shl z
        val rad = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        val y = floor((1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) / 2.0 * n).toInt()
        return y.coerceIn(0, n - 1)
    }
}
