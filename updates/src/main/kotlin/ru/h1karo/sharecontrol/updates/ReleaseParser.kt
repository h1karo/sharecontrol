package ru.h1karo.sharecontrol.updates

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import java.io.StringReader
import java.security.MessageDigest

internal class Listing(
    val tag: String,
    val marker: String?,
    assetElements: JsonArray,
) {
    // Older releases need no asset validation once a newer compatible release has been selected.
    val assets: Map<String, Asset> by lazy { assetElements.parseAssets() }
}

internal data class Asset(
    val id: Long,
    val digest: String?,
    val state: String?,
)

internal data class ReleasePage(
    val rawCount: Int,
    val listings: List<Listing>,
)

internal object ReleaseParser {
    private const val MANIFEST_ASSET = "sharecontrol-release.json"
    private const val EXPECTED_MARKER = "<!-- sharecontrol-release-schema: 1 -->"
    private const val SCHEMA_VERSION = 1
    private val markerPattern = Regex("<!--\\s*sharecontrol-release-schema:\\s*([^>]*)-->")

    fun listings(json: String): List<Listing> = page(json).listings

    fun page(json: String): ReleasePage {
        val releases = parseJson(json).asJsonArray("release response")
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
                val containsManifest =
                    assetElements.any { assetElement ->
                        assetElement.isJsonObject && assetElement.asJsonObject.get("name")?.let { name ->
                            name.isJsonPrimitive && name.asJsonPrimitive.isString && name.asString == MANIFEST_ASSET
                        } == true
                    }
                if (marker == null && !containsManifest) {
                    return@mapNotNull null
                }
                Listing(tag, marker, assetElements)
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

        val manifestAsset =
            listing.assets[MANIFEST_ASSET]
                ?: throw IllegalArgumentException("Release manifest asset is missing")
        require(manifestAsset.state == null || manifestAsset.state == "uploaded") {
            "Release manifest asset is not fully uploaded"
        }
        manifestAsset.digest?.let { digest ->
            val hash = MessageDigest.getInstance("SHA-256").digest(json.toByteArray()).toHexString()
            require(digestMatches(digest, hash)) { "Manifest and release asset digests conflict" }
        }
        val root = parseJson(json).asJsonObject("release manifest")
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
        return Release(version, channel, artifacts)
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

    private fun parseJson(json: String): JsonElement =
        try {
            JsonReader(StringReader(json)).use { reader ->
                reader.strictness = Strictness.STRICT
                JsonParser.parseReader(reader).also {
                    require(reader.peek() == com.google.gson.stream.JsonToken.END_DOCUMENT) {
                        "Release metadata has trailing JSON content"
                    }
                }
            }
        } catch (exception: JsonParseException) {
            throw IllegalArgumentException("Release metadata is not valid JSON", exception)
        }
}

private fun JsonObject.parseArtifact(listing: Listing): Artifact {
    val file = requiredString("file")
    val sha256 = requiredString("sha256")
    require(Regex("[0-9a-fA-F]{64}").matches(sha256)) { "Artifact SHA-256 digest is invalid" }
    val platform = requiredString("platform")
    require(platform.isNotBlank()) { "Artifact platform is empty" }
    val minimumJava = requiredInt("minimumJava")
    require(minimumJava > 0) { "Artifact minimum Java feature version is invalid" }
    val environments =
        requiredArray("testedEnvironments").map { environmentElement ->
            val environment = environmentElement.asJsonObject("tested environment")
            val minecraftVersion = environment.requiredString("minecraftVersion")
            val paperBuild = environment.requiredInt("paperBuild")
            val javaRuntime = environment.requiredString("javaRuntime")
            require(minecraftVersion.isNotBlank()) { "Tested Minecraft version is empty" }
            require(paperBuild > 0) { "Tested Paper build ID is invalid" }
            require(javaRuntime.isNotBlank()) { "Tested Java runtime is empty" }
            TestedEnvironment(minecraftVersion, paperBuild, javaRuntime)
        }
    require(environments.isNotEmpty()) { "Artifact has no tested environments" }
    if (platform == "paper") {
        require(file == PAPER_ARTIFACT) { "Paper artifact filename is invalid" }
    }
    val releaseAsset =
        listing.assets[file]
            ?: throw IllegalArgumentException("Declared artifact '$file' is missing from the release")
    require(releaseAsset.state == null || releaseAsset.state == "uploaded") {
        "Declared release asset is not fully uploaded"
    }
    releaseAsset.digest?.let { digest ->
        require(digestMatches(digest, sha256)) { "Manifest and release asset digests conflict" }
    }
    return Artifact(file, sha256.lowercase(), platform, minimumJava, environments)
}

private fun JsonArray.parseAssets(): Map<String, Asset> {
    val assets = linkedMapOf<String, Asset>()
    forEach { assetElement ->
        val asset = assetElement.asJsonObject("release asset")
        val name = asset.requiredString("name")
        require(name.isNotBlank()) { "Release asset name is empty" }
        val id = asset.requiredLong("id")
        require(id > 0) { "Invalid asset ID for $name" }
        val digest = asset.optionalString("digest")
        val state = asset.optionalString("state")
        require(assets.putIfAbsent(name, Asset(id, digest, state)) == null) {
            "Release contains duplicate asset '$name'"
        }
    }
    return assets
}

private fun JsonElement.asJsonObject(description: String): JsonObject {
    require(isJsonObject) { "$description must be a JSON object" }
    return asJsonObject
}

private fun JsonElement.asJsonArray(description: String): JsonArray {
    require(isJsonArray) { "$description must be a JSON array" }
    return asJsonArray
}

private fun JsonObject.requiredArray(name: String): JsonArray =
    get(name)?.takeUnless(JsonElement::isJsonNull)?.asJsonArray("'$name'")
        ?: throw IllegalArgumentException("Required array '$name' is missing")

private fun JsonObject.requiredString(name: String): String = requireNotNull(optionalString(name)) { "Missing $name" }

private fun JsonObject.optionalString(name: String): String? =
    get(name)?.takeUnless(JsonElement::isJsonNull)?.let { value ->
        require(value.isJsonPrimitive && value.asJsonPrimitive.isString) { "'$name' must be a string" }
        value.asString
    }

private fun JsonObject.requiredInt(name: String): Int =
    requiredLong(name).let { value ->
        require(value in Int.MIN_VALUE..Int.MAX_VALUE) { "Integer out of range: $name" }
        value.toInt()
    }

private fun JsonObject.requiredLong(name: String): Long {
    val number = get(name)
    require(number != null && number.isJsonPrimitive && number.asJsonPrimitive.isNumber) { "Expected integer: $name" }
    return requireNotNull(number.asString.toLongOrNull()) { "Invalid integer: $name" }
}

private fun JsonObject.requiredBoolean(name: String): Boolean =
    get(name)?.takeUnless(JsonElement::isJsonNull)?.let { value ->
        require(value.isJsonPrimitive && value.asJsonPrimitive.isBoolean) { "'$name' must be a boolean" }
        value.asBoolean
    } ?: throw IllegalArgumentException("Required boolean '$name' is missing")

private fun digestMatches(
    actual: String,
    expected: String,
): Boolean {
    val normalized = actual.removePrefix("sha256:")
    return Regex("[0-9a-fA-F]{64}").matches(normalized) && normalized.equals(expected, ignoreCase = true)
}

private const val PAPER_ARTIFACT = "ShareControl-Paper.jar"
