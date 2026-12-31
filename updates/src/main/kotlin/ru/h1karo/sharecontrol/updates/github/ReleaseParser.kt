// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.github

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive

internal object ReleaseParser {
    private val markerPattern = Regex("<!--\\s*sharecontrol-release-schema:\\s*([^>]*)-->")

    fun page(json: String): Page {
        val releases = parseReleaseJson(json).asJsonArray("release response")
        val listings =
            releases.mapNotNull { element ->
                val release = element.asJsonObject("release")
                if (release.requiredBoolean("draft") || release.requiredBoolean("prerelease")) {
                    return@mapNotNull null
                }

                val tag = release.requiredString("tag_name")
                val body = release.optionalString("body")
                val marker = body?.let(::findMarker)
                val assetElements = release.requiredArray("assets")
                val containsManifest = assetElements.any(::isManifestAsset)
                if (marker == null && !containsManifest) {
                    return@mapNotNull null
                }

                Listing(tag = tag, marker = marker, assetElements = assetElements)
            }

        return Page(releases.size(), listings)
    }

    private fun isManifestAsset(asset: JsonElement): Boolean {
        val name = (asset as? JsonObject)?.get("name") as? JsonPrimitive ?: return false
        return name.isString && name.asString == MANIFEST_ASSET
    }

    private fun findMarker(body: String): String? {
        val matches =
            markerPattern
                .findAll(body)
                .map { match ->
                    "<!-- sharecontrol-release-schema: ${match.groupValues[1].trim()} -->"
                }.distinct()
                .toList()

        return when {
            matches.size > 1 -> "invalid"
            matches.isNotEmpty() -> matches.single()
            body.contains("<!-- sharecontrol-release-schema:") -> "invalid"
            else -> null
        }
    }

    internal class Page(
        val rawCount: Int,
        val listings: List<Listing>,
    )
}
