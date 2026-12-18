package com.vicemaps.vicenav.net

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Non-2xx HTTP answer from a remote service. */
class HttpStatusException(val code: Int, message: String, val body: String = "") : IOException(message)

/**
 * Shared HTTP client for the public OSM services (Photon, OSRM). Every request carries a
 * descriptive User-Agent, as their usage policies require.
 */
object ViceHttp {
    const val USER_AGENT = "ViceNav/1.2 (https://github.com/shadyMUI/vicenav)"

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("User-Agent", USER_AGENT).build())
            }
            .build()
    }
}

/**
 * GET [url] and return the body as text. Cancelling the coroutine cancels the HTTP call, so a
 * superseded autocomplete request does not keep running.
 */
suspend fun OkHttpClient.getText(url: HttpUrl): String = suspendCancellableCoroutine { continuation ->
    val call = newCall(Request.Builder().url(url).get().build())
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(
        object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    val body = it.body?.string().orEmpty()
                    if (it.isSuccessful) {
                        continuation.resume(body)
                    } else {
                        continuation.resumeWithException(
                            HttpStatusException(it.code, "HTTP ${it.code} from ${url.host}", body),
                        )
                    }
                }
            }
        },
    )
}

/** POST a JSON [body] to [url] and return the response body as text (Valhalla routing). */
suspend fun OkHttpClient.postJson(url: HttpUrl, body: String): String = suspendCancellableCoroutine { continuation ->
    val request = Request.Builder()
        .url(url)
        .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
        .build()
    val call = newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(
        object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    val text = it.body?.string().orEmpty()
                    if (it.isSuccessful) {
                        continuation.resume(text)
                    } else {
                        continuation.resumeWithException(
                            HttpStatusException(it.code, "HTTP ${it.code} from ${url.host}", text),
                        )
                    }
                }
            }
        },
    )
}
