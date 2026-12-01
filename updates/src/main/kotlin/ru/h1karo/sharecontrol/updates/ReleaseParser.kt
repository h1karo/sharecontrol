// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.security.MessageDigest

private const val MANIFEST_ASSET = "sharecontrol-release.json"
private val ARTIFACT_FILENAME_PATTERN = Regex("ShareControl-[A-Za-z0-9][A-Za-z0-9._-]*\\.jar")
private val PLATFORM_TYPE_PATTERN = Regex("[a-z][a-z0-9]*(?:-[a-z0-9]+)*")
private val SHA_256_PATTERN = Regex("[0-9a-fA-F]{64}")

internal class Listing(
    val tag: String,
    val marker: String?,
    assetElements: JsonArray,
) {
    // Defer validation for older releases when a newer compatible release has already been selected.
    private val assets by lazy { assetElements.parseAssets() }

    val manifestAsset by lazy { publishedAsset(MANIFEST_ASSET) }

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
}

internal data class Asset(
    val id: Long,
    val digest: String?,
)

internal data class ReleasePage(
    val rawCount: Int,
    val listings: List<Listing>,
)

internal object ReleaseParser {
    private const val EXPECTED_MARKER = "<!-- sharecontrol-release-schema: 1 -->"
    private const val SCHEMA_VERSION = 1
    private val markerPattern = Regex("<!--\\s*sharecontrol-release-schema:\\s*([^>]*)-->")

    fun listings(json: String): List<Listing> = page(json).listings

    fun page(json: String): ReleasePage {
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

        return ReleasePage(releases.size(), listings)
    }

    fun manifest(
        listing: Listing,
        json: String,
    ): Release {
        require(listing.marker == null || listing.marker == EXPECTED_MARKER) {
            "Release producer marker is unsupported or malformed"
        }

        listing.manifestAsset.digest?.let { digest ->
            val hash = MessageDigest.getInstance("SHA-256").digest(json.toByteArray()).toHexString()
            require(digestMatches(digest, hash)) { "Manifest and release asset digests conflict" }
        }

        val root = parseReleaseJson(json).asJsonObject("release manifest")
        require(root.requiredInt("schemaVersion") == SCHEMA_VERSION) {
            "Release manifest schema is unsupported"
        }

        val version = root.requiredString("version")
        require(version.isNotBlank()) { "Release manifest version is empty" }
        require(listing.tag.startsWith("v") && version == listing.tag.removePrefix("v")) {
            "Manifest version does not match release tag '${listing.tag}'"
        }

        require(ProductVersion.parse(version).stable) { "Release manifest version is not stable" }

        val channel = root.requiredString("channel")
        require(channel == "stable") { "Release manifest channel is unsupported" }

        val artifactEntries = root.requiredArray("artifacts")
        require(artifactEntries.size() > 0) { "Release manifest has no artifacts" }
        val artifacts =
            artifactEntries.map { element ->
                element.asJsonObject("artifact").parseArtifact(listing)
            }

        require(artifacts.map(Artifact::file).distinct().size == artifacts.size) {
            "Release manifest contains duplicate artifact filenames"
        }

        return Release(version = version, channel = channel, artifacts = artifacts)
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
}

private fun JsonObject.parseArtifact(listing: Listing): Artifact {
    val file = requiredString("file")
    require(ARTIFACT_FILENAME_PATTERN.matches(file)) { "Artifact filename is invalid" }

    val sha256 = requiredString("sha256")
    require(SHA_256_PATTERN.matches(sha256)) { "Artifact SHA-256 digest is invalid" }

    val minimumJava = requiredInt("minimumJava")
    require(minimumJava > 0) { "Artifact minimum Java feature version is invalid" }

    val environments =
        requiredArray("testedEnvironments").map { element ->
            element.asJsonObject("tested environment").parseTestedEnvironment()
        }
    require(environments.isNotEmpty()) { "Artifact has no tested environments" }

    listing.publishedAsset(file).digest?.let { digest ->
        require(digestMatches(digest, sha256)) { "Manifest and release asset digests conflict" }
    }

    return Artifact(
        file = file,
        sha256 = sha256.lowercase(),
        minimumJava = minimumJava,
        testedEnvironments = environments,
    )
}

private fun JsonObject.parseTestedEnvironment(): TestedEnvironment {
    val minecraftVersion = requiredString("minecraftVersion")
    require(minecraftVersion.isNotBlank()) { "Tested Minecraft version is empty" }

    val platform =
        get("platform")?.asJsonObject("tested platform")
            ?: throw IllegalArgumentException("Required tested platform is missing")
    val type = platform.requiredString("type")
    require(PLATFORM_TYPE_PATTERN.matches(type)) { "Tested platform type is invalid" }

    val version = platform.requiredString("version")
    require(version.isNotBlank()) { "Tested platform version is empty" }

    val javaRuntime = requiredString("javaRuntime")
    Runtime.Version.parse(javaRuntime)

    return TestedEnvironment(minecraftVersion, PlatformVersion(type, version), javaRuntime)
}

private fun JsonElement.asJsonObject(description: String): JsonObject {
    require(isJsonObject) { "$description must be a JSON object" }
    return asJsonObject
}

private fun JsonElement.asJsonArray(description: String): JsonArray {
    require(isJsonArray) { "$description must be a JSON array" }
    return asJsonArray
}

private fun JsonObject.requiredArray(name: String): JsonArray {
    val value =
        get(name)?.takeUnless(JsonElement::isJsonNull)
            ?: throw IllegalArgumentException("Required array '$name' is missing")
    return value.asJsonArray("'$name'")
}

private fun JsonObject.requiredString(name: String): String {
    val value = optionalString(name)
    return requireNotNull(value) { "Missing $name" }
}

private fun JsonObject.optionalString(name: String): String? {
    val value = get(name)?.takeUnless(JsonElement::isJsonNull) ?: return null

    require(value.isJsonPrimitive && value.asJsonPrimitive.isString) { "'$name' must be a string" }
    return value.asString
}

private fun JsonObject.requiredInt(name: String): Int {
    val value = requiredLong(name)
    require(value in Int.MIN_VALUE..Int.MAX_VALUE) { "Integer out of range: $name" }
    return value.toInt()
}

private fun JsonObject.requiredLong(name: String): Long {
    val number = get(name)
    require(number != null && number.isJsonPrimitive) { "Expected integer: $name" }

    val primitive = number.asJsonPrimitive
    require(primitive.isNumber) { "Expected integer: $name" }
    return requireNotNull(number.asString.toLongOrNull()) { "Invalid integer: $name" }
}

private fun JsonObject.requiredBoolean(name: String): Boolean {
    val value =
        get(name)?.takeUnless(JsonElement::isJsonNull)
            ?: throw IllegalArgumentException("Required boolean '$name' is missing")
    require(value.isJsonPrimitive) { "'$name' must be a boolean" }

    val primitive = value.asJsonPrimitive
    require(primitive.isBoolean) { "'$name' must be a boolean" }
    return primitive.asBoolean
}

private fun digestMatches(
    actual: String,
    expected: String,
): Boolean {
    val normalized = actual.removePrefix("sha256:")
    val validDigest = SHA_256_PATTERN.matches(normalized)
    return validDigest && normalized.equals(expected, ignoreCase = true)
}
