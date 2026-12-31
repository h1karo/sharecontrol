// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.github

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

internal fun listingFor(
    root: JsonObject,
    manifest: String,
    manifestFile: Path? = null,
    jarFile: Path? = null,
): Listing {
    val assets = JsonArray()
    assets.add(
        uploadedAsset(
            name = "sharecontrol-release.json",
            id = 1,
            size = manifest.toByteArray().size.toLong(),
            digest = manifestFile?.let(::sha256),
        ),
    )
    root.getAsJsonArray("artifacts").forEachIndexed { index, element ->
        val artifact = element.asJsonObject
        assets.add(jarAsset(artifact, index + 2L, jarFile))
    }
    return Listing(
        tag = "v${root.get("version").asString}",
        marker = "<!-- sharecontrol-release-schema: 1 -->",
        assetElements = assets,
    )
}

private fun jarAsset(
    artifact: JsonObject,
    id: Long,
    jarFile: Path?,
): JsonObject {
    val file = artifact.get("file").asString
    val matchingJar = jarFile?.takeIf { it.fileName?.toString() == file }
    val digest = matchingJar?.let(::sha256) ?: artifact.get("sha256").asString
    return uploadedAsset(
        name = file,
        id = id,
        size = matchingJar?.let(Files::size) ?: 5,
        digest = "sha256:$digest",
    )
}

private fun uploadedAsset(
    name: String,
    id: Long,
    size: Long,
    digest: String? = null,
): JsonObject =
    JsonObject().apply {
        addProperty("name", name)
        addProperty("id", id)
        addProperty("size", size)
        addProperty("state", "uploaded")
        digest?.let { addProperty("digest", it) }
    }

private fun sha256(path: Path): String =
    MessageDigest
        .getInstance("SHA-256")
        .digest(Files.readAllBytes(path))
        .toHexString()
