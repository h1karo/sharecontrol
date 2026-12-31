// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.github

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.CharacterCodingException
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal class GitHubTransportTest {
    @Test
    fun redirectsRetainTheOriginalAcceptHeaderAndByteLimit() {
        val listing = URI.create("https://example.invalid/releases")
        val manifest = URI.create("https://example.invalid/releases/assets/1")
        val requests = mutableListOf<HttpRequest>()
        withServer(requests) { transport ->
            assertEquals(4 * 1024 * 1024, transport.requestText(listing).length)
            assertEquals(256 * 1024, transport.requestText(manifest).length)
            assertEquals(2, requests.size)
            assertThrows(IOException::class.java) { transport.requestText(URI.create("$listing/large")) }
            assertThrows(IOException::class.java) { transport.requestText(URI.create("$manifest/large")) }
            assertEquals(
                listOf("application/vnd.github+json", "application/octet-stream"),
                requests.filter { it.uri().path == "/download" }.map { it.headers().firstValue("Accept").get() },
            )
            assertTrue(requests.all { it.timeout().get() == Duration.ofSeconds(15) })
        }
    }

    @Test
    fun rejectsUnsafeRedirectsAndStopsAfterFiveHops() {
        val requests = mutableListOf<HttpRequest>()
        withServer(requests) { transport ->
            for (path in listOf("plain", "credentials", "missing", "status")) {
                assertThrows(IllegalArgumentException::class.java) {
                    transport.requestText(URI.create("https://example.invalid/$path"))
                }
            }

            assertEquals(4, requests.size)
            assertThrows(IllegalArgumentException::class.java) {
                transport.requestText(URI.create("https://example.invalid/loop"))
            }
            assertEquals(6, requests.count { it.uri().path == "/loop" })
            assertThrows(CharacterCodingException::class.java) {
                transport.requestText(URI.create("https://example.invalid/invalid"))
            }
        }
    }

    @Test
    fun deadlineAndInterruptionCancelAnUnfinishedExchange() {
        val stalled = PendingResponse(TimeoutException())
        val transport = GitHubTransport { _, _ -> stalled }
        val uri = URI.create("https://example.invalid")
        val failure = assertThrows(IOException::class.java) { transport.requestText(uri) }
        assertInstanceOf(TimeoutException::class.java, failure.cause)
        assertTrue(stalled.isCancelled)

        val interrupted = PendingResponse(InterruptedException())
        val second = GitHubTransport { _, _ -> interrupted }
        assertThrows(InterruptedException::class.java) { second.requestText(uri) }
        assertTrue(interrupted.isCancelled)
    }

    private class PendingResponse(
        private val failure: Exception,
    ) : CompletableFuture<HttpResponse<ByteArray>>() {
        override fun get(
            timeout: Long,
            unit: TimeUnit,
        ): HttpResponse<ByteArray> {
            assertEquals(15000L, unit.toMillis(timeout))
            throw failure
        }
    }

    private fun withServer(
        requests: MutableList<HttpRequest>,
        check: (GitHubTransport) -> Unit,
    ) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange -> exchange.use(::respond) }
        server.start()

        try {
            HttpClient.newHttpClient().use { client ->
                val origin = URI.create("http://127.0.0.1:${server.address.port}")
                val transport =
                    GitHubTransport { request, handler ->
                        requests.add(request)
                        val local =
                            HttpRequest
                                .newBuilder(request) { _, _ -> true }
                                .uri(origin.resolve(request.uri().rawPath))
                                .build()
                        client.sendAsync(local, handler)
                    }
                check(transport)
            }
        } finally {
            server.stop(0)
        }
    }

    private fun respond(exchange: com.sun.net.httpserver.HttpExchange) {
        val path = exchange.requestURI.path
        val location =
            when (path) {
                "/plain" -> "http://example.invalid/"
                "/credentials" -> "https://user@example.invalid/"
                "/loop" -> "/loop"
                "/releases/large", "/releases/assets/1/large" -> "/download"
                else -> null
            }
        if (location != null) {
            exchange.responseHeaders.add("Location", location)
        }

        if (location != null || path == "/missing") {
            exchange.sendResponseHeaders(302, -1)
            return
        }

        val limit = if (exchange.requestHeaders.getFirst("Accept") == "application/octet-stream") 262144 else 4194304
        val body =
            when (path) {
                "/invalid" -> byteArrayOf(-1)
                "/download" -> ByteArray(limit + 1)
                else -> ByteArray(limit)
            }
        exchange.sendResponseHeaders(if (path == "/status") 503 else 200, body.size.toLong())
        exchange.responseBody.write(body)
    }
}
