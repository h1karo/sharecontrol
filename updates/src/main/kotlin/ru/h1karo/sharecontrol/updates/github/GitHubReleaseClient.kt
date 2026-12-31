// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.github

import ru.h1karo.sharecontrol.updates.release.PlatformVersionCompatibility
import ru.h1karo.sharecontrol.updates.release.Release
import ru.h1karo.sharecontrol.updates.release.ReleaseCandidate
import ru.h1karo.sharecontrol.updates.release.SelectionInput
import ru.h1karo.sharecontrol.updates.release.SelectionResult
import ru.h1karo.sharecontrol.updates.release.selectRelease
import java.io.IOException
import java.net.URI

/** Reads bounded GitHub release pages and validates manifests before selecting an update. */
class GitHubReleaseClient internal constructor(
    platformVersionCompatibility: Map<String, PlatformVersionCompatibility>,
    private val getText: (URI) -> String,
) {
    private val platformVersionCompatibility = java.util.Map.copyOf(platformVersionCompatibility)

    internal constructor(getText: (URI) -> String) : this(emptyMap(), getText)

    internal constructor(platformVersionCompatibility: Map<String, PlatformVersionCompatibility>) :
        this(platformVersionCompatibility, GitHubTransport()::requestText)

    constructor() : this(emptyMap(), GitHubTransport()::requestText)

    /** Maps invalid metadata and I/O failures to Unavailable and preserves worker interruption. */
    fun check(input: SelectionInput): SelectionResult =
        try {
            var manifestRequests = 0
            val candidates =
                fetchListings().map { listing ->
                    ReleaseCandidate(listing.tag) {
                        require(manifestRequests < MAX_MANIFEST_REQUESTS) {
                            "GitHub release metadata exceeded the manifest validation limit"
                        }
                        manifestRequests++

                        readManifest(listing)
                    }
                }
            selectRelease(input, candidates, platformVersionCompatibility)
        } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            SelectionResult.Unavailable("GitHub release request was interrupted")
        } catch (failure: IOException) {
            SelectionResult.Unavailable(failure.message ?: "GitHub release metadata is unavailable")
        } catch (failure: IllegalArgumentException) {
            SelectionResult.Unavailable(failure.message ?: "GitHub release metadata is invalid")
        }

    private fun readManifest(listing: Listing): Release {
        val assetId = listing.manifestAsset.id
        val uri = URI.create("$API_ROOT/repos/$REPOSITORY/releases/assets/$assetId")
        return ReleaseManifestReader.read(listing, getText(uri))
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
    }
}
