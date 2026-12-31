// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.github

import com.google.gson.JsonObject
import ru.h1karo.sharecontrol.updates.release.Artifact
import ru.h1karo.sharecontrol.updates.release.PlatformVersion
import ru.h1karo.sharecontrol.updates.release.ProductVersion
import ru.h1karo.sharecontrol.updates.release.Release
import ru.h1karo.sharecontrol.updates.release.TestedEnvironment
import java.security.MessageDigest

private val ARTIFACT_FILENAME_PATTERN = Regex("ShareControl-[A-Za-z0-9][A-Za-z0-9._-]*\\.jar")
private val PLATFORM_TYPE_PATTERN = Regex("[a-z][a-z0-9]*(?:-[a-z0-9]+)*")
private val SHA_256_PATTERN = Regex("[0-9a-fA-F]{64}")

internal object ReleaseManifestReader {
    private const val EXPECTED_MARKER = "<!-- sharecontrol-release-schema: 1 -->"
    private const val SCHEMA_VERSION = 1

    fun read(
        listing: Listing,
        json: String,
    ): Release {
        checkIdentity(listing, json)
        val root = parseReleaseJson(json).asJsonObject("release manifest")
        val version = readVersion(root, listing.tag)
        val channel = root.requiredString("channel")
        require(channel == "stable") { "Release manifest channel is unsupported" }

        return Release(version = version, channel = channel, artifacts = readArtifacts(root, listing))
    }

    private fun checkIdentity(
        listing: Listing,
        json: String,
    ) {
        require(listing.marker == null || listing.marker == EXPECTED_MARKER) {
            "Release producer marker is unsupported or malformed"
        }

        listing.manifestAsset.digest?.let { digest ->
            val hash = MessageDigest.getInstance("SHA-256").digest(json.toByteArray()).toHexString()
            require(digestMatches(digest, hash)) { "Manifest and release asset digests conflict" }
        }
    }

    private fun readVersion(
        root: JsonObject,
        tag: String,
    ): String {
        require(root.requiredInt("schemaVersion") == SCHEMA_VERSION) {
            "Release manifest schema is unsupported"
        }

        val version = root.requiredString("version")
        require(version.isNotBlank()) { "Release manifest version is empty" }
        require(tag.startsWith("v") && version == tag.removePrefix("v")) {
            "Manifest version does not match release tag '$tag'"
        }

        require(ProductVersion.parse(version).stable) { "Release manifest version is not stable" }
        return version
    }

    private fun readArtifacts(
        root: JsonObject,
        listing: Listing,
    ): List<Artifact> {
        val artifactEntries = root.requiredArray("artifacts")
        require(artifactEntries.size() > 0) { "Release manifest has no artifacts" }
        val artifacts =
            artifactEntries.map { element ->
                element.asJsonObject("artifact").parseArtifact(listing)
            }

        require(artifacts.map(Artifact::file).distinct().size == artifacts.size) {
            "Release manifest contains duplicate artifact filenames"
        }

        return artifacts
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

    return TestedEnvironment(minecraftVersion, PlatformVersion(type = type, version = version), javaRuntime)
}

private fun digestMatches(
    actual: String,
    expected: String,
): Boolean {
    val normalized = actual.removePrefix("sha256:")
    val validDigest = SHA_256_PATTERN.matches(normalized)
    return validDigest && normalized.equals(expected, ignoreCase = true)
}
