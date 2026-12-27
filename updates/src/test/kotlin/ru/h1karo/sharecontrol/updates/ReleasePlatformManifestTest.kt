// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

internal class ReleasePlatformManifestTest {
    @Test
    fun mixedManifestSelectsTheExactPlatformAndMinecraftCombination() {
        val (listing, release) = mixedFixture()

        assertEquals(
            "ShareControl-Paper26.3.jar",
            select(release, listing, PlatformVersion("paper", "265"), "26.3").file,
        )
        assertEquals(
            "ShareControl-Fabric26.4.jar",
            select(release, listing, PlatformVersion("fabric", "0.17.2"), "26.4").file,
        )
        assertEquals(
            "ShareControl-Quilt26.3.jar",
            select(release, listing, PlatformVersion("quilt", "0.28.1"), "26.3").file,
        )
        assertEquals(
            SelectionResult.NoCompatibleBuild,
            selectResult(release, listing, PlatformVersion("future-loader", "9.0"), "26.3"),
        )
    }

    @Test
    fun doesNotCombinePlatformAndMinecraftVersionsFromDifferentEnvironments() {
        val (listing, release) = mixedFixture()

        val result = selectResult(release, listing, PlatformVersion("paper", "265"), "26.4")

        assertEquals(SelectionResult.NoCompatibleBuild, result)
    }

    @Test
    fun rejectsTwoArtifactsTestedForTheSamePlatformVersion() {
        val json = fixture("manifest-mixed.json")
        val root = JsonParser.parseString(json).asJsonObject
        val paper = root.getAsJsonArray("artifacts").first().asJsonObject
        val duplicate =
            paper.deepCopy().apply {
                addProperty("file", "ShareControl-Paper26.3-alt.jar")
                addProperty("sha256", "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff")
            }
        root.getAsJsonArray("artifacts").add(duplicate)
        val manifest = root.toString()
        val listing = listingFor(root, manifest)

        val failure =
            assertThrows(IllegalArgumentException::class.java) {
                val release = ReleaseParser.manifest(listing, manifest)
                selectResult(release, listing, PlatformVersion("paper", "265"), "26.3")
            }

        assertTrue(failure.message.orEmpty().contains("Ambiguous artifacts"))
    }

    @Test
    fun rejectsDuplicateArtifactFilenamesAndNonStringPlatformVersions() {
        val source = fixture("manifest-mixed.json")
        val duplicateRoot = JsonParser.parseString(source).asJsonObject
        val paper = duplicateRoot.getAsJsonArray("artifacts").first().asJsonObject
        duplicateRoot.getAsJsonArray("artifacts").add(paper.deepCopy())
        val duplicateManifest = duplicateRoot.toString()
        val duplicateListing = listingFor(duplicateRoot, duplicateManifest)

        assertThrows(IllegalArgumentException::class.java) {
            ReleaseParser.manifest(duplicateListing, duplicateManifest)
        }

        val numericRoot = JsonParser.parseString(source).asJsonObject
        val environment =
            numericRoot
                .getAsJsonArray("artifacts")
                .first()
                .asJsonObject
                .getAsJsonArray("testedEnvironments")
                .first()
                .asJsonObject
        environment.getAsJsonObject("platform").addProperty("version", 265)
        val numericManifest = numericRoot.toString()
        val numericListing = listingFor(numericRoot, numericManifest)

        assertThrows(IllegalArgumentException::class.java) {
            ReleaseParser.manifest(numericListing, numericManifest)
        }
    }

    @Test
    fun generatedReleaseManifestSelectsTheVerifiedJar() {
        val manifestPath = System.getenv("SHARECONTROL_RELEASE_MANIFEST")
        val evidencePath = System.getenv("SHARECONTROL_RELEASE_EVIDENCE")
        val jarPath = System.getenv("SHARECONTROL_RELEASE_JAR")
        assumeTrue(manifestPath != null && evidencePath != null && jarPath != null)

        val manifestFile = Path.of(requireNotNull(manifestPath))
        val evidence = JsonParser.parseString(Files.readString(Path.of(requireNotNull(evidencePath)))).asJsonObject
        val jar = Path.of(requireNotNull(jarPath))
        val manifestJson = Files.readString(manifestFile)
        val root = JsonParser.parseString(manifestJson).asJsonObject
        val listing = listingFor(root, manifestJson, manifestFile, jar)
        val release = ReleaseParser.manifest(listing, manifestJson)
        val artifact = release.artifacts.single()
        val environments = evidence.getAsJsonArray("testedEnvironments")
        val manifestEnvironments = artifact.testedEnvironments

        assertEquals(evidence.get("version").asString, release.version)
        assertEquals(evidence.get("file").asString, artifact.file)
        assertEquals(jar.fileName.toString(), artifact.file)
        assertEquals(evidence.get("sha256").asString, artifact.sha256)
        assertEquals(environments.size(), manifestEnvironments.size)

        if (evidence.has("servers")) {
            checkPaperRange(release, listing, artifact)
        }

        environments.forEach { element ->
            val tested = element.asJsonObject
            val platformObject = tested.getAsJsonObject("platform")
            val minecraftVersion = tested.get("minecraftVersion").asString
            val javaRuntime = tested.get("javaRuntime").asString
            val platform = PlatformVersion(platformObject.get("type").asString, platformObject.get("version").asString)
            val javaFeature = Runtime.Version.parse(javaRuntime).feature()
            val manifestEnvironment =
                manifestEnvironments.single {
                    it.minecraftVersion == minecraftVersion &&
                        it.platform == platform &&
                        it.javaRuntime == javaRuntime
                }
            val result =
                selectResult(
                    release,
                    listing,
                    platform,
                    minecraftVersion,
                    javaFeature,
                )
            val update = assertInstanceOf(SelectionResult.Update::class.java, result)

            assertEquals(artifact.file, update.artifact.file)
            assertEquals(artifact.sha256, update.artifact.sha256)
            assertEquals(manifestEnvironment.platform, platform)
            assertTrue(artifact.minimumJava <= javaFeature)
        }
    }

    private fun checkPaperRange(
        release: Release,
        listing: Listing,
        artifact: Artifact,
    ) {
        val builds =
            artifact.testedEnvironments
                .filter { it.minecraftVersion == "26.3" && it.platform.type == "paper" }
                .map { it.platform.version.toInt() }
        if (builds.isEmpty()) {
            return
        }

        assertEquals(273, builds.min())
        assertEquals(
            SelectionResult.NoCompatibleBuild,
            selectResult(release, listing, PlatformVersion("paper", "272"), "26.3"),
        )
        assertEquals(
            SelectionResult.NoCompatibleBuild,
            selectResult(release, listing, PlatformVersion("paper", "273"), "99.0"),
        )

        val latest = builds.max()
        if (latest > 274) {
            val between = PlatformVersion("paper", (273 + (latest - 273) / 2).toString())
            assertEquals(artifact, select(release, listing, between, "26.3"))
        }
    }

    private fun mixedFixture(): Pair<Listing, Release> {
        val manifest = fixture("manifest-mixed.json")
        val root = JsonParser.parseString(manifest).asJsonObject
        val listing = listingFor(root, manifest)
        return listing to ReleaseParser.manifest(listing, manifest)
    }

    private fun listingFor(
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
            val file = artifact.get("file").asString
            val matchingJar = jarFile?.takeIf { it.fileName?.toString() == file }
            val digest = matchingJar?.let(::sha256) ?: artifact.get("sha256").asString
            assets.add(
                uploadedAsset(
                    name = file,
                    id = index + 2L,
                    size = matchingJar?.let(Files::size) ?: 5,
                    digest = "sha256:$digest",
                ),
            )
        }
        return Listing(
            tag = "v${root.get("version").asString}",
            marker = "<!-- sharecontrol-release-schema: 1 -->",
            assetElements = assets,
        )
    }

    private fun select(
        release: Release,
        listing: Listing,
        platform: PlatformVersion,
        minecraftVersion: String,
    ): Artifact =
        assertInstanceOf(
            SelectionResult.Update::class.java,
            selectResult(release, listing, platform, minecraftVersion),
        ).artifact

    private fun selectResult(
        release: Release,
        listing: Listing,
        platform: PlatformVersion,
        minecraftVersion: String,
        javaFeature: Int = 25,
    ): SelectionResult =
        selectRelease(
            SelectionInput(
                platform = platform,
                minecraftVersion = minecraftVersion,
                javaFeature = javaFeature,
                channel = "stable",
                installedVersion = "0.0.0-dev",
            ),
            listOf(listing),
            mapOf("paper" to numericBuilds),
        ) { release }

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

    private fun fixture(name: String): String =
        requireNotNull(javaClass.getResource("/ru/h1karo/sharecontrol/updates/$name")) {
            "Missing fixture $name"
        }.readText()
}
