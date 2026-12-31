// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.updates.github.Listing
import ru.h1karo.sharecontrol.updates.github.ReleaseManifestReader
import ru.h1karo.sharecontrol.updates.github.listingFor
import ru.h1karo.sharecontrol.updates.release.Artifact
import ru.h1karo.sharecontrol.updates.release.PlatformVersion
import ru.h1karo.sharecontrol.updates.release.Release
import ru.h1karo.sharecontrol.updates.release.ReleaseCandidate
import ru.h1karo.sharecontrol.updates.release.SelectionInput
import ru.h1karo.sharecontrol.updates.release.SelectionResult
import ru.h1karo.sharecontrol.updates.release.numericBuilds
import ru.h1karo.sharecontrol.updates.release.selectRelease
import java.nio.file.Files
import java.nio.file.Path

internal class ReleasePlatformManifestTest {
    @Test
    fun mixedManifestSelectsTheExactPlatformAndMinecraftCombination() {
        val (listing, release) = mixedFixture()

        assertEquals(
            "ShareControl-Paper26.3.jar",
            select(release, listing, PlatformVersion(type = "paper", version = "265"), "26.3").file,
        )
        assertEquals(
            "ShareControl-Fabric26.4.jar",
            select(release, listing, PlatformVersion(type = "fabric", version = "0.17.2"), "26.4").file,
        )
        assertEquals(
            "ShareControl-Quilt26.3.jar",
            select(release, listing, PlatformVersion(type = "quilt", version = "0.28.1"), "26.3").file,
        )
        assertEquals(
            SelectionResult.NoCompatibleBuild,
            selectResult(release, listing, PlatformVersion(type = "future-loader", version = "9.0"), "26.3"),
        )
    }

    @Test
    fun doesNotCombinePlatformAndMinecraftVersionsFromDifferentEnvironments() {
        val (listing, release) = mixedFixture()

        val result = selectResult(release, listing, PlatformVersion(type = "paper", version = "265"), "26.4")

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
                val release = ReleaseManifestReader.read(listing, manifest)
                selectResult(release, listing, PlatformVersion(type = "paper", version = "265"), "26.3")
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
            ReleaseManifestReader.read(duplicateListing, duplicateManifest)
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
            ReleaseManifestReader.read(numericListing, numericManifest)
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
        val listing = listingFor(root, manifestJson, manifestFile = manifestFile, jarFile = jar)
        val release = ReleaseManifestReader.read(listing, manifestJson)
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
            val platform =
                PlatformVersion(
                    type = platformObject.get("type").asString,
                    version = platformObject.get("version").asString,
                )
            val javaFeature = Runtime.Version.parse(javaRuntime).feature()
            val manifestEnvironment =
                manifestEnvironments.single {
                    val sameTarget = it.minecraftVersion == minecraftVersion && it.platform == platform
                    sameTarget && it.javaRuntime == javaRuntime
                }
            val result = selectResult(release, listing, platform, minecraftVersion, javaFeature)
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
            selectResult(release, listing, PlatformVersion(type = "paper", version = "272"), "26.3"),
        )
        assertEquals(
            SelectionResult.NoCompatibleBuild,
            selectResult(release, listing, PlatformVersion(type = "paper", version = "273"), "99.0"),
        )

        val latest = builds.max()
        if (latest > 274) {
            val between = PlatformVersion(type = "paper", version = (273 + (latest - 273) / 2).toString())
            assertEquals(artifact, select(release, listing, between, "26.3"))
        }
    }

    private fun mixedFixture(): Pair<Listing, Release> {
        val manifest = fixture("manifest-mixed.json")
        val root = JsonParser.parseString(manifest).asJsonObject
        val listing = listingFor(root, manifest)
        return listing to ReleaseManifestReader.read(listing, manifest)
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
            listOf(ReleaseCandidate(listing.tag) { release }),
            mapOf("paper" to numericBuilds),
        )

    private fun fixture(name: String): String =
        requireNotNull(javaClass.getResource("/ru/h1karo/sharecontrol/updates/$name")) {
            "Missing fixture $name"
        }.readText()
}
