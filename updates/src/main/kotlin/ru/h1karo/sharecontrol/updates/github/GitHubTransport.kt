// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.github

import java.io.IOException
import java.net.ProtocolException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Bounds each HTTPS exchange through body completion, including redirects. */
internal class GitHubTransport(
    private val send: (HttpRequest, HttpResponse.BodyHandler<ByteArray>) -> CompletableFuture<HttpResponse<ByteArray>> =
        { request, handler -> httpClient.sendAsync(request, handler) },
) {
    /** Transfer and decoding failures preserve their causes. Interruption and cancellation propagate to the worker. */
    fun requestText(uri: URI): String {
        requireSecureUri(uri)
        val manifest = uri.path.contains("/releases/assets/")
        val limit = if (manifest) MAX_MANIFEST_BYTES else MAX_LISTING_BYTES
        val accept = if (manifest) "application/octet-stream" else "application/vnd.github+json"
        var current = uri
        for (count in 0..MAX_REDIRECTS) {
            val bytes = HttpResponse.BodyHandlers.ofByteArray()
            val response = fetch(request(current, accept), HttpResponse.BodyHandlers.limiting(bytes, limit.toLong()))
            if (response.statusCode() !in REDIRECT_STATUS_CODES) {
                if (response.statusCode() !in SUCCESS_STATUS_CODES) {
                    throw IOException("GitHub returned HTTP ${response.statusCode()}")
                }

                return decode(response.body())
            }

            if (count == MAX_REDIRECTS) {
                break
            }

            current = redirect(current, response)
        }

        throw ProtocolException("GitHub redirect limit exceeded")
    }

    private fun request(
        uri: URI,
        accept: String,
    ): HttpRequest =
        HttpRequest
            .newBuilder(uri)
            .timeout(REQUEST_TIMEOUT)
            .header("User-Agent", "ShareControl-Update-Checker")
            .header("Accept", accept)
            .header("X-GitHub-Api-Version", "2022-11-28")
            .GET()
            .build()

    private fun redirect(
        current: URI,
        response: HttpResponse<ByteArray>,
    ): URI {
        val location =
            response.headers().firstValue("Location").orElseThrow {
                ProtocolException("GitHub returned a redirect without a location")
            }
        return try {
            val next = current.resolve(location)
            requireSecureUri(next)
            next
        } catch (failure: IllegalArgumentException) {
            throw IOException("GitHub returned an unsafe redirect", failure)
        }
    }

    private fun decode(body: ByteArray): String {
        val decoder = StandardCharsets.UTF_8.newDecoder()
        decoder.onMalformedInput(CodingErrorAction.REPORT)
        decoder.onUnmappableCharacter(CodingErrorAction.REPORT)
        return decoder.decode(ByteBuffer.wrap(body)).toString()
    }

    // Keep the deadline active until the last byte of the bounded body arrives.
    private fun fetch(
        request: HttpRequest,
        handler: HttpResponse.BodyHandler<ByteArray>,
    ): HttpResponse<ByteArray> {
        val response = send(request, handler)

        try {
            return response.get(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
        } catch (failure: TimeoutException) {
            throw IOException("GitHub metadata request timed out", failure)
        } catch (failure: ExecutionException) {
            throw exchangeFailure(failure)
        } finally {
            if (!response.isDone) {
                response.cancel(true)
            }
        }
    }

    private fun exchangeFailure(failure: ExecutionException): Exception =
        when (val cause = failure.cause ?: failure) {
            is CancellationException -> cause
            is InterruptedException -> cause
            else -> IOException("GitHub metadata request failed", cause)
        }

    private fun requireSecureUri(uri: URI) {
        require(uri.scheme.equals("https", ignoreCase = true) && uri.host != null && uri.userInfo == null) {
            "GitHub request must use a secure HTTPS URL"
        }
    }

    private companion object {
        const val MAX_LISTING_BYTES = 4 * 1024 * 1024
        const val MAX_MANIFEST_BYTES = 256 * 1024
        const val MAX_REDIRECTS = 5
        val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(5)
        val REQUEST_TIMEOUT: Duration = Duration.ofSeconds(15)

        val httpClient: HttpClient by lazy {
            HttpClient
                .newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build()
        }

        private val SUCCESS_STATUS_CODES = 200..299
        private val REDIRECT_STATUS_CODES = setOf(301, 302, 303, 307, 308)
    }
}
