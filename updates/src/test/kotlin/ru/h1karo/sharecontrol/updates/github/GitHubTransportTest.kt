// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.github

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ProtocolException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.CharacterCodingException
import java.time.Duration
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal class GitHubTransportTest {
    @ParameterizedTest
    @CsvSource(
        "/releases, listing, application/vnd.github+json, 4194304",
        "/releases/assets/1, manifest, application/octet-stream, 262144",
    )
    fun redirectsRetainTheOriginalAcceptHeaderAndByteLimit(
        path: String,
        target: String,
        accept: String,
        limit: Int,
    ) {
        val uri = URI.create("https://example.invalid$path")
        val requests = mutableListOf<HttpRequest>()
        withServer(requests) { transport ->
            assertEquals(limit, transport.requestText(uri).length)
            assertEquals(limit, transport.requestText(URI.create("$uri/exact")).length)
            val failure = assertThrows(IOException::class.java) { transport.requestText(URI.create("$uri/large")) }
            assertInstanceOf(IOException::class.java, failure.cause)
            assertEquals(
                listOf(path, "$path/exact", "/$target/exact", "$path/large", "/$target/large"),
                requests.map { it.uri().path },
            )

            for (request in requests) {
                assertEquals(accept, request.headers().firstValue("Accept").get(), request.uri().toString())
                assertEquals(Duration.ofSeconds(15), request.timeout().get())
            }
        }
    }

    @ParameterizedTest
    @CsvSource(
        "plain, unsafe redirect",
        "credentials, unsafe redirect",
        "missing, without a location",
        "status, HTTP 503",
    )
    fun rejectsInvalidResponseBeforeAnotherRequest(
        path: String,
        reason: String,
    ) {
        val requests = mutableListOf<HttpRequest>()
        withServer(requests) { transport ->
            val failure =
                assertThrows(IOException::class.java) {
                    transport.requestText(URI.create("https://example.invalid/$path"))
                }
            assertTrue(failure.message.orEmpty().contains(reason))
            assertEquals("/$path", requests.single().uri().path)
        }
    }

    @Test
    fun stopsAfterFiveRedirects() {
        val requests = mutableListOf<HttpRequest>()
        withServer(requests) { transport ->
            assertThrows(ProtocolException::class.java) {
                transport.requestText(URI.create("https://example.invalid/loop"))
            }
            assertEquals(6, requests.count { it.uri().path == "/loop" })
        }
    }

    @Test
    fun rejectsMalformedUtf8() {
        withServer(mutableListOf()) { transport ->
            assertThrows(CharacterCodingException::class.java) {
                transport.requestText(URI.create("https://example.invalid/invalid"))
            }
        }
    }

    @Test
    fun failedExchangePropagatesCancellationAndInterruption() {
        val uri = URI.create("https://example.invalid")
        for (cause in listOf(CancellationException(), InterruptedException())) {
            val transport = GitHubTransport { _, _ -> CompletableFuture.failedFuture(CompletionException(cause)) }
            val failure = assertThrows(cause.javaClass) { transport.requestText(uri) }
            assertSame(cause, failure)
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

    private fun respond(exchange: HttpExchange) {
        val path = exchange.requestURI.path
        val location = findRedirect(path)
        if (location != null) {
            exchange.responseHeaders.add("Location", location)
        }

        if (location != null || path == "/missing") {
            exchange.sendResponseHeaders(302, -1)
            return
        }

        val body = responseBody(path)
        exchange.sendResponseHeaders(if (path == "/status") 503 else 200, body.size.toLong())
        exchange.responseBody.write(body)
    }

    private fun findRedirect(path: String): String? =
        when (path) {
            "/plain" -> "http://example.invalid/"
            "/credentials" -> "https://user@example.invalid/"
            "/loop" -> "/loop"
            "/releases/large", "/releases/exact" -> "/listing/${path.substringAfterLast('/')}"
            "/releases/assets/1/large", "/releases/assets/1/exact" -> "/manifest/${path.substringAfterLast('/')}"
            else -> null
        }

    private fun responseBody(path: String): ByteArray =
        when (path) {
            "/invalid" -> byteArrayOf(-1)
            "/status" -> byteArrayOf()
            "/releases", "/listing/exact" -> ByteArray(4194304)
            "/listing/large" -> ByteArray(4194305)
            "/releases/assets/1", "/manifest/exact" -> ByteArray(262144)
            "/manifest/large" -> ByteArray(262145)
            else -> error("Unexpected request $path")
        }
}
