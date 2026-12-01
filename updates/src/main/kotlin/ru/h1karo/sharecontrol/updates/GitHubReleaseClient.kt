// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Reads bounded GitHub release pages and validates manifests before selecting an update. */
class GitHubReleaseClient internal constructor(
    private val platformVersionCompatibility: Map<String, PlatformVersionCompatibility>,
    private val getText: (URI) -> String,
) {
    internal constructor(getText: (URI) -> String) : this(emptyMap(), getText)

    internal constructor(platformVersionCompatibility: Map<String, PlatformVersionCompatibility>) :
        this(platformVersionCompatibility, ::requestText)

    constructor() : this(emptyMap(), ::requestText)

    fun check(input: SelectionInput): SelectionResult =
        try {
            var manifestRequests = 0
            val listings = fetchListings()
            selectRelease(input, listings, platformVersionCompatibility) { listing ->
                require(manifestRequests < MAX_MANIFEST_REQUESTS) {
                    "GitHub release metadata exceeded the manifest validation limit"
                }
                manifestRequests++

                val uri = URI.create("$API_ROOT/repos/$REPOSITORY/releases/assets/${listing.manifestAsset.id}")
                ReleaseParser.manifest(listing, getText(uri))
            }
        } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            SelectionResult.Unavailable("GitHub release request was interrupted")
        } catch (failure: IOException) {
            SelectionResult.Unavailable(failure.message ?: "GitHub release metadata is unavailable")
        } catch (failure: IllegalArgumentException) {
            SelectionResult.Unavailable(failure.message ?: "GitHub release metadata is invalid")
        }

    private fun fetchListings(): List<Listing> {
        val listings = mutableListOf<Listing>()
        for (page in 1..MAX_RELEASE_PAGES) {
            val uri = URI.create("$API_ROOT/repos/$REPOSITORY/releases?per_page=$PAGE_SIZE&page=$page")
            val result = ReleaseParser.page(getText(uri))
            listings += result.listings

            if (result.rawCount < PAGE_SIZE) {
                return listings
            }
        }

        throw IllegalArgumentException("GitHub release listing exceeded the $MAX_RELEASE_PAGES page limit")
    }

    private companion object {
        const val API_ROOT = "https://api.github.com"
        const val REPOSITORY = "h1karo/sharecontrol"
        const val PAGE_SIZE = 100
        const val MAX_RELEASE_PAGES = 10
        const val MAX_MANIFEST_REQUESTS = 25
        const val MAX_LISTING_BYTES = 4 * 1024 * 1024
        const val MAX_MANIFEST_BYTES = 256 * 1024
        const val MAX_REDIRECTS = 5
        val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(5)
        val REQUEST_TIMEOUT: Duration = Duration.ofSeconds(15)

        val httpClient: HttpClient =
            HttpClient
                .newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build()

        fun requestText(uri: URI): String {
            requireSecureUri(uri)

            var currentUri = uri
            repeat(MAX_REDIRECTS + 1) { redirectCount ->
                val request =
                    HttpRequest
                        .newBuilder(currentUri)
                        .timeout(REQUEST_TIMEOUT)
                        .header("User-Agent", "ShareControl-Update-Checker")
                        .header(
                            "Accept",
                            if (isManifestUri(uri)) "application/octet-stream" else "application/vnd.github+json",
                        ).header("X-GitHub-Api-Version", "2022-11-28")
                        .GET()
                        .build()
                val limit = if (isManifestUri(uri)) MAX_MANIFEST_BYTES else MAX_LISTING_BYTES
                val bytes = HttpResponse.BodyHandlers.ofByteArray()
                val handler = HttpResponse.BodyHandlers.limiting(bytes, limit.toLong())
                val response = fetch(request, handler)

                if (response.statusCode() in REDIRECT_STATUS_CODES) {
                    require(redirectCount < MAX_REDIRECTS) { "GitHub redirect limit exceeded" }
                    val location =
                        response.headers().firstValue("Location").orElseThrow {
                            IllegalArgumentException("GitHub returned a redirect without a location")
                        }
                    currentUri = currentUri.resolve(location)
                    requireSecureUri(currentUri)
                } else {
                    require(response.statusCode() in SUCCESS_STATUS_CODES) {
                        "GitHub returned HTTP ${response.statusCode()}"
                    }

                    val decoder = StandardCharsets.UTF_8.newDecoder()
                    decoder.onMalformedInput(CodingErrorAction.REPORT)
                    decoder.onUnmappableCharacter(CodingErrorAction.REPORT)
                    return decoder.decode(ByteBuffer.wrap(response.body())).toString()
                }
            }

            throw IllegalArgumentException("GitHub redirect limit exceeded")
        }

        // Keep the deadline active until the last byte of the bounded body arrives.
        private fun fetch(
            request: HttpRequest,
            handler: HttpResponse.BodyHandler<ByteArray>,
        ): HttpResponse<ByteArray> {
            val response = httpClient.sendAsync(request, handler)

            try {
                return response.get(REQUEST_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
            } catch (failure: TimeoutException) {
                throw IOException("GitHub metadata request timed out", failure)
            } catch (failure: ExecutionException) {
                val cause = failure.cause ?: failure
                val reason = cause.message ?: cause.javaClass.simpleName
                throw IOException("GitHub metadata request failed: $reason", cause)
            } finally {
                if (!response.isDone) {
                    response.cancel(true)
                }
            }
        }

        private fun isManifestUri(uri: URI): Boolean = uri.path.contains("/releases/assets/")

        private fun requireSecureUri(uri: URI) {
            require(uri.scheme.equals("https", ignoreCase = true) && uri.host != null && uri.userInfo == null) {
                "GitHub request must use a secure HTTPS URL"
            }
        }

        private val SUCCESS_STATUS_CODES = 200..299
        private val REDIRECT_STATUS_CODES = setOf(301, 302, 303, 307, 308)
    }
}
