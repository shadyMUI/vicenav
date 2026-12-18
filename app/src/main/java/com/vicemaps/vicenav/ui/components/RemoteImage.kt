package com.vicemaps.vicenav.ui.components

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.vicemaps.vicenav.net.ViceHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

private const val IMAGE_CACHE_KB = 16 * 1024

private val imageCache = object : LruCache<String, ImageBitmap>(IMAGE_CACHE_KB) {
    override fun sizeOf(key: String, value: ImageBitmap): Int =
        (value.width * value.height * 4 / 1024).coerceAtLeast(1)
}

/**
 * Loads and caches a remote bitmap for the POI card photos (Wikimedia Commons thumbnails).
 * Returns null while loading or on any failure.
 */
@Composable
fun rememberRemoteImage(url: String?): ImageBitmap? {
    var image by remember(url) {
        mutableStateOf(url?.let { imageCache.get(it) })
    }
    LaunchedEffect(url) {
        val target = url ?: return@LaunchedEffect
        if (image != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) { downloadBitmap(target) }
        if (loaded != null) imageCache.put(target, loaded)
        image = loaded
    }
    return image
}

private fun downloadBitmap(url: String): ImageBitmap? = runCatching {
    val request = Request.Builder().url(url).build()
    ViceHttp.client.newCall(request).execute().use { response ->
        if (!response.isSuccessful) return@use null
        val bytes = response.body?.bytes() ?: return@use null
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }
}.getOrNull()
