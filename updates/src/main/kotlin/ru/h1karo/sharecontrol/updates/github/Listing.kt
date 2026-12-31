// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.github

import com.google.gson.JsonArray
import com.google.gson.JsonObject

internal const val MANIFEST_ASSET = "sharecontrol-release.json"

internal class Listing(
    val tag: String,
    val marker: String?,
    assetElements: JsonArray,
) {
    private val elements = assetElements.deepCopy()

    // Defer validation for older releases when a newer compatible release has already been selected.
    private val assets by lazy { elements.parseAssets() }

    val manifestAsset by lazy { publishedAsset(MANIFEST_ASSET) }

    /** Requires a complete uploaded asset, or throws IllegalArgumentException. */
    fun publishedAsset(name: String): Asset {
        val asset = requireNotNull(assets[name]) { "Release $tag is missing $name" }
        val state = asset.requiredString("state")
        require(state == "uploaded") { "$name in $tag is not fully uploaded" }

        val size = asset.requiredLong("size")
        require(size > 0) { "$name in $tag is empty" }

        val id = asset.requiredLong("id")
        require(id > 0) { "Invalid asset ID for $name in $tag" }

        return Asset(id, asset.optionalString("digest"))
    }

    private fun JsonArray.parseAssets(): Map<String, JsonObject> {
        val assets = linkedMapOf<String, JsonObject>()
        forEach { assetElement ->
            val asset = assetElement.asJsonObject("release asset")
            val name = asset.requiredString("name")
            require(name.isNotBlank()) { "Release asset name is empty" }

            require(assets.putIfAbsent(name, asset) == null) {
                "Release contains duplicate asset '$name'"
            }
        }

        return assets
    }

    internal data class Asset(
        val id: Long,
        val digest: String?,
    )
}
