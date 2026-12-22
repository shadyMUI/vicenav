package com.vicemaps.vicenav.net

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** Uses a one-shot server on the loopback interface, no real network. */
class ViceHttpTest {
    /** Answers one request with [response] as is, then closes the connection. */
    private fun <T> withServer(response: String, block: suspend (HttpUrl) -> T): T =
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            thread(isDaemon = true) {
                runCatching {
                    server.accept().use { socket ->
                        val input = socket.getInputStream().bufferedReader()
                        var contentLength = 0
                        while (true) {
                            val line = input.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = line.substringAfter(':').trim().toInt()
                            }
                        }
                        repeat(contentLength) { input.read() }
                        socket.getOutputStream().apply {
                            write(response.toByteArray())
                            flush()
                        }
                    }
                }
            }
            runBlocking {
                withTimeout(10_000L) { block("http://127.0.0.1:${server.localPort}/".toHttpUrl()) }
            }
        }

    private val client = OkHttpClient.Builder().retryOnConnectionFailure(false).build()

    @Test
    fun `connection dropped inside the body is reported as an error`() {
        val truncated = "HTTP/1.1 200 OK\r\nContent-Length: 1000\r\n\r\n{\"routes\":"
        val get = withServer(truncated) { url -> runCatching { client.getText(url) } }
        assertTrue(get.toString(), get.exceptionOrNull() is IOException)
        val post = withServer(truncated) { url -> runCatching { client.postJson(url, "{}") } }
        assertTrue(post.toString(), post.exceptionOrNull() is IOException)
    }

    @Test
    fun `body and error status are returned to the caller`() {
        assertEquals("ciao", withServer("HTTP/1.1 200 OK\r\nContent-Length: 4\r\n\r\nciao") { client.getText(it) })
        val failed = withServer("HTTP/1.1 429 Too Many\r\nContent-Length: 4\r\n\r\nslow") { url ->
            runCatching { client.postJson(url, "{}") }
        }.exceptionOrNull() as HttpStatusException
        assertEquals(429, failed.code)
        assertEquals("slow", failed.body)
    }
}
