package com.vicemaps.vicenav.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.net.ViceHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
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
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/**
 * Tiny loopback HTTP proxy in front of the OpenFreeMap tile/font servers.
 *
 * The map always loads its tiles and glyphs from http://127.0.0.1:<port>/...: every request is
 * served from the on-disk cache when present, otherwise fetched online and cached. The offline
 * download screen only has to pre-fill that cache for a bounding box, and the same map then works
 * with no network inside the downloaded area (tiles include the POI layer).
 */
object OfflineMapServer {
    private const val REMOTE = "https://tiles.openfreemap.org"
    private const val CACHE_DIR_NAME = "offline_map_cache"
    private val json = Json { ignoreUnknownKeys = true }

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
                    break
                }
                Thread {
                    runCatching { handleConnection(app, clientSocket) }
                    runCatching { clientSocket.close() }
                }.apply {
                    isDaemon = true
                    name = "vicenav-offline-client"
                }.start()
            }
        }.apply {
            isDaemon = true
            name = "vicenav-offline-server"
        }.start()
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

    private fun cacheFile(context: Context, path: String): File =
        File(cacheDir(context), cacheRelativePath(path))

    private fun hasNetwork(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** Fetches (or reads from cache) the remote `/planet` TileJSON document. */
    fun loadTileJson(context: Context, refresh: Boolean = false): String? {
        val file = cacheFile(context, "planet.json")
        if (refresh && hasNetwork(context)) {
            runCatching { fetchToFile(context, "/planet", file) }
        }
        if (!file.exists() || file.length() == 0L) {
            if (hasNetwork(context)) runCatching { fetchToFile(context, "/planet", file) }
        }
        return if (file.exists() && file.length() > 0L) {
            runCatching { file.readText() }.getOrNull()
        } else {
            null
        }
    }

    /** Returns the remote tile path template, e.g. `/planet/<version>/{z}/{x}/{y}.pbf`. */
    fun tilePathTemplate(context: Context): String? {
        val raw = loadTileJson(context, refresh = true) ?: return null
        return runCatching {
            val root = json.parseToJsonElement(raw).jsonObject
            val tiles = root["tiles"]?.jsonArray ?: return null
            val url = tiles.firstOrNull()?.jsonPrimitive?.content ?: return null
            tilePathFromUrl(url)
        }.getOrNull()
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
        val file = cacheFile(context, path)
        if (file.exists() && file.length() > 0L) return true
        if (!hasNetwork(context)) return false
        return runCatching { fetchToFile(context, path, file) }.getOrDefault(false)
    }

    private fun fetchToFile(context: Context, path: String, file: File): Boolean {
        val request = Request.Builder().url(REMOTE + path).get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return false
            val bytes = response.body?.bytes() ?: return false
            if (bytes.isEmpty()) return false
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
            return true
        }
    }

    private fun handleConnection(context: Context, socket: Socket) {
        socket.soTimeout = 10_000
        val input = socket.getInputStream()
        val output = socket.getOutputStream()
        val requestLine = readLine(input) ?: return
        while (true) {
            val header = readLine(input) ?: break
            if (header.isEmpty()) break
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
            respond(output, 404, "text/plain", ByteArray(0))
            return
        }
        val rewritten = raw.replace(REMOTE, "http://127.0.0.1:$port")
        respond(output, 200, "application/json", rewritten.toByteArray())
    }

    private fun serveAsset(context: Context, path: String, output: OutputStream) {
        val file = cacheFile(context, path)
        if (!file.exists() || file.length() == 0L) {
            if (!hasNetwork(context) || !runCatching { fetchToFile(context, path, file) }.getOrDefault(false)) {
                respond(output, 404, "text/plain", ByteArray(0))
                return
            }
        }
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: ByteArray(0)
        val contentType = if (path.startsWith("/fonts/")) "application/x-protobuf" else "application/x-protobuf"
        respond(output, 200, contentType, bytes)
    }

    private fun respond(output: OutputStream, code: Int, contentType: String, body: ByteArray) {
        val reason = if (code == 200) "OK" else "Not Found"
        val header = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n" +
            "\r\n"
        output.write(header.toByteArray())
        if (body.isNotEmpty()) output.write(body)
        output.flush()
    }

    private fun readLine(input: InputStream): String? {
        val builder = StringBuilder()
        var byte = input.read()
        if (byte == -1) return null
        while (byte != -1 && byte != '\n'.code) {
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
)

/** JSON-file persistence for the list of downloaded areas. */
object OfflineRegionStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun file(context: Context): File = File(OfflineMapServer.cacheDir(context), "regions.json")

    fun load(context: Context): List<OfflineRegion> {
        val target = file(context)
        if (!target.exists()) return emptyList()
        return runCatching {
            json.decodeFromString<List<OfflineRegion>>(target.readText())
        }.getOrDefault(emptyList())
    }

    fun save(context: Context, regions: List<OfflineRegion>) {
        file(context).writeText(json.encodeToString(regions))
    }

    fun add(context: Context, region: OfflineRegion): List<OfflineRegion> {
        val updated = listOf(region) + load(context).filterNot { it.id == region.id }
        save(context, updated)
        return updated
    }

    fun remove(context: Context, id: String): List<OfflineRegion> {
        val updated = load(context).filterNot { it.id == id }
        save(context, updated)
        return updated
    }
}

/**
 * Pre-fetches vector tiles (with the POI layer), glyphs and TileJSON for a circular area around
 * [center]. Tile zooms 11..15 cover regional view down to street/POI level.
 */
object OfflineMapDownloader {
    const val MIN_RADIUS_KM = 1f
    const val MAX_RADIUS_KM = 10f
    const val MIN_ZOOM = 11
    const val MAX_ZOOM = 15
    private const val APPROX_BYTES_PER_TILE = 140_000L
    private val FONTS = listOf(
        "/fonts/Noto%20Sans%20Regular/0-255.pbf",
        "/fonts/Noto%20Sans%20Bold/0-255.pbf",
    )

    private data class TileKey(val z: Int, val x: Int, val y: Int)

    private fun tileKeys(center: GeoPoint, radiusKm: Double): List<TileKey> {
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

    fun estimateTileCount(center: GeoPoint, radiusKm: Double): Int =
        tileKeys(center, radiusKm).size + FONTS.size

    private fun tilePaths(center: GeoPoint, radiusKm: Double, template: String): List<String> =
        tileKeys(center, radiusKm).map { tile ->
            template
                .replace("{z}", tile.z.toString())
                .replace("{x}", tile.x.toString())
                .replace("{y}", tile.y.toString())
        }

    /** Deletes cached tiles that are not part of any [regions] entry. */
    fun pruneCache(context: Context, regions: List<OfflineRegion>) {
        val app = context.applicationContext
        val cache = OfflineMapServer.cacheDir(app)
        val template = OfflineMapServer.tilePathTemplate(app) ?: return
        val keep = HashSet<String>()
        keep.add("planet.json")
        FONTS.forEach { keep.add(OfflineMapServer.cacheRelativePath(it)) }
        regions.forEach { region ->
            tilePaths(GeoPoint(region.lat, region.lon), region.radiusKm, template).forEach { path ->
                keep.add(OfflineMapServer.cacheRelativePath(path))
            }
        }
        cache.walkBottomUp().forEach { file ->
            if (file.isFile) {
                val relative = file.relativeTo(cache).invariantSeparatorsPath
                if (relative != "regions.json" && relative !in keep) file.delete()
            } else if (file != cache && file.list()?.isEmpty() == true) {
                file.delete()
            }
        }
    }

    fun estimateBytes(center: GeoPoint, radiusKm: Double): Long =
        estimateTileCount(center, radiusKm) * APPROX_BYTES_PER_TILE

    suspend fun download(
        context: Context,
        center: GeoPoint,
        radiusKm: Double,
        onProgress: (downloaded: Int, total: Int) -> Unit,
    ): OfflineRegion = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        OfflineMapServer.ensureStarted(app)
        val template = OfflineMapServer.tilePathTemplate(app)
            ?: throw IllegalStateException("Tile non disponibili")
        val clampedRadius = radiusKm.coerceIn(MIN_RADIUS_KM.toDouble(), MAX_RADIUS_KM.toDouble())
        val paths = ArrayList<String>()
        paths.addAll(tilePaths(center, clampedRadius, template))
        paths.addAll(FONTS)
        val total = paths.size
        var done = 0
        var bytes = 0L
        onProgress(0, total)
        for (path in paths) {
            if (!currentCoroutineContext().isActive) break
            if (OfflineMapServer.downloadToCache(app, path)) {
                val file = File(OfflineMapServer.cacheDir(app), OfflineMapServer.cacheRelativePath(path))
                bytes += file.length()
            }
            done++
            if (done % 4 == 0 || done == total) onProgress(done, total)
        }
        currentCoroutineContext().ensureActive()
        onProgress(done, total)
        val region = OfflineRegion(
            id = UUID.randomUUID().toString(),
            lat = center.lat,
            lon = center.lon,
            radiusKm = clampedRadius,
            tiles = done,
            bytes = bytes,
            createdAt = System.currentTimeMillis(),
        )
        OfflineRegionStore.add(app, region)
        region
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
