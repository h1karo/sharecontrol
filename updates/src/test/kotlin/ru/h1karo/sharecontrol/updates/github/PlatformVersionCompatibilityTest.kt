// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.github

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.updates.release.PlatformVersion
import ru.h1karo.sharecontrol.updates.release.PlatformVersionCompatibility
import ru.h1karo.sharecontrol.updates.release.SelectionInput
import ru.h1karo.sharecontrol.updates.release.SelectionResult
import ru.h1karo.sharecontrol.updates.release.numericBuilds
import java.net.URI

internal class PlatformVersionCompatibilityTest {
    private val canonicalPaperBuilds =
        object : PlatformVersionCompatibility {
            override fun validateTestedVersion(testedVersion: String) {
                require(testedVersion.toIntOrNull()?.let { it > 0 } == true) {
                    "Tested Paper build ID is invalid"
                }
            }

            override fun rank(
                testedVersion: String,
                runningVersion: String,
            ): Int? = testedVersion.toInt().takeIf { it <= runningVersion.toInt() }
        }

    @Test
    fun platformPolicyExtendsExactMatchForItsOwnPlatform() {
        val input = paperInput("274")
        assertEquals(SelectionResult.NoCompatibleBuild, releaseClient().check(input))
        assertEquals(
            "ShareControl-Paper26.3.jar",
            assertInstanceOf(
                SelectionResult.Update::class.java,
                releaseClient(compatibility = mapOf("paper" to numericBuilds)).check(input),
            ).artifact.file,
        )
        assertEquals(
            "ShareControl-Paper26.3.jar",
            assertInstanceOf(
                SelectionResult.Update::class.java,
                releaseClient().check(input.copy(platform = PlatformVersion(type = "paper", version = "265"))),
            ).artifact.file,
        )
    }

    @Test
    fun extendedCompatibilityStillRequiresMatchingGameJavaAndChannel() {
        val input = paperInput("274")
        assertEquals(
            SelectionResult.NoCompatibleBuild,
            releaseClient(compatibility = mapOf("paper" to numericBuilds)).check(
                input.copy(minecraftVersion = "26.4"),
            ),
        )
        assertEquals(
            SelectionResult.NoCompatibleBuild,
            releaseClient(compatibility = mapOf("paper" to numericBuilds)).check(input.copy(javaFeature = 24)),
        )
        assertEquals(
            SelectionResult.NoCompatibleBuild,
            releaseClient(compatibility = mapOf("paper" to numericBuilds)).check(input.copy(channel = "beta")),
        )
        assertEquals(
            SelectionResult.NoCompatibleBuild,
            releaseClient(compatibility = mapOf("fabric" to numericBuilds)).check(input),
        )
    }

    @Test
    fun callerMutationCannotReplaceThePlatformPolicy() {
        val policies = mutableMapOf("paper" to numericBuilds)
        val client = releaseClient(compatibility = policies)
        policies.clear()

        val result = client.check(paperInput("274"))
        val update = assertInstanceOf(SelectionResult.Update::class.java, result)
        assertEquals("ShareControl-Paper26.3.jar", update.artifact.file)
    }

    @Test
    fun ranksCompatibleJarsIndependentlyOfManifestOrder() {
        val lower = paperJar("ShareControl-Paper273.jar", "273")
        val higher = paperJar("ShareControl-Paper280.jar", "280")
        for (artifacts in listOf(listOf(lower, higher), listOf(higher, lower))) {
            val client = paperRelease(artifacts)
            assertEquals(SelectionResult.NoCompatibleBuild, client.check(paperInput("272")))
            assertSelected(lower, client.check(paperInput("273")))
            assertSelected(lower, client.check(paperInput("279")))
            assertSelected(higher, client.check(paperInput("280")))
            assertSelected(higher, client.check(paperInput("281")))
        }
    }

    @Test
    fun malformedPaperEvidenceStopsFallback() {
        assertInstanceOf(
            SelectionResult.Unavailable::class.java,
            fallbackClient(newerBuild = "0").check(paperInput("281").copy(installedVersion = "1.2.1")),
        )
    }

    @Test
    fun malformedPaperEvidenceIsRejectedEvenWhenJavaAndMinecraftFiltersWouldExcludeIt() {
        assertInstanceOf(
            SelectionResult.Unavailable::class.java,
            fallbackClient(newerBuild = "0", newerMinecraft = "26.4", newerMinimumJava = 26)
                .check(paperInput("281").copy(installedVersion = "1.2.1")),
        )
    }

    @Test
    fun validIncompatiblePaperBuildAllowsFallbackToOlderCompatibleRelease() {
        val result =
            fallbackClient(newerBuild = "300")
                .check(paperInput("281").copy(installedVersion = "1.2.1"))

        assertEquals("1.2.2", assertInstanceOf(SelectionResult.Update::class.java, result).version)
    }

    @Test
    fun ranksOnlyEnvironmentsAndArtifactsThatPassSharedFilters() {
        val baseline = paperJar("ShareControl-Paper273.jar", "273")
        val candidate = paperJar("ShareControl-Paper280.jar", "280", minimumJava = 26, javaRuntime = "26.0.1")
        val mixed = paperJar("ShareControl-Mixed.jar", "272")
        val environments = mixed.getAsJsonArray("testedEnvironments")
        environments.add(testedEnvironment(build = "281", minecraft = "26.4"))
        environments.add(testedEnvironment(build = "281", type = "fabric"))
        val client = paperRelease(listOf(baseline, candidate, mixed))
        val input = paperInput("281")

        assertSelected(baseline, client.check(input))
        assertSelected(candidate, client.check(input.copy(javaFeature = 26)))
        assertSelected(mixed, client.check(input.copy(minecraftVersion = "26.4")))
    }

    @Test
    fun treatsOnlyDistinctJarsWithTheBestRankAsAmbiguous() {
        val lower = paperJar("ShareControl-Paper273.jar", "273")
        val otherLower = paperJar("ShareControl-Other273.jar", "273")
        val higher = paperJar("ShareControl-Paper280.jar", "280")
        val environments = higher.getAsJsonArray("testedEnvironments")
        environments.add(testedEnvironment(build = "274"))
        environments.add(testedEnvironment(build = "280", javaRuntime = "26.0.1"))
        val client = paperRelease(listOf(lower, otherLower, higher))

        assertSelected(higher, client.check(paperInput("281")))
        assertSelected(higher, client.check(paperInput("274")))
        assertAmbiguous(client.check(paperInput("273")))

        val otherHigher = paperJar("ShareControl-Other280.jar", "280")
        val tiedBest = paperRelease(listOf(higher, otherHigher, lower))
        assertAmbiguous(tiedBest.check(paperInput("281")))
    }

    private fun fallbackClient(
        newerBuild: String,
        newerMinecraft: String = "26.3",
        newerMinimumJava: Int = 25,
    ): GitHubReleaseClient {
        val newerRoot = JsonParser.parseString(sampleManifest()).asJsonObject
        val newerArtifact = newerRoot.getAsJsonArray("artifacts").first().asJsonObject
        newerArtifact.addProperty("minimumJava", newerMinimumJava)
        val newerEnvironment = newerArtifact.getAsJsonArray("testedEnvironments").first().asJsonObject
        newerEnvironment.getAsJsonObject("platform").addProperty("version", newerBuild)
        newerEnvironment.addProperty("minecraftVersion", newerMinecraft)

        val olderRoot = JsonParser.parseString(sampleManifest()).asJsonObject
        olderRoot.addProperty("version", "1.2.2")
        val olderEnvironment =
            olderRoot
                .getAsJsonArray("artifacts")
                .first()
                .asJsonObject
                .getAsJsonArray("testedEnvironments")
                .first()
                .asJsonObject
        olderEnvironment.getAsJsonObject("platform").addProperty("version", "265")

        return releaseClient(
            listOf(newerRoot.toString(), olderRoot.toString()),
            mapOf("paper" to canonicalPaperBuilds),
        )
    }

    private fun paperRelease(artifacts: List<JsonObject>): GitHubReleaseClient {
        val root = JsonParser.parseString(sampleManifest()).asJsonObject
        root.add("artifacts", JsonArray().apply { artifacts.forEach(::add) })
        return releaseClient(root.toString(), mapOf("paper" to numericBuilds))
    }

    private fun paperInput(build: String): SelectionInput =
        SelectionInput(
            platform = PlatformVersion(type = "paper", version = build),
            minecraftVersion = "26.3",
            javaFeature = 25,
            channel = "stable",
            installedVersion = "0.0.0-dev",
        )

    private fun paperJar(
        file: String,
        build: String,
        minimumJava: Int = 25,
        javaRuntime: String = "25.0.5.1+2-LTS",
    ): JsonObject =
        JsonObject().apply {
            addProperty("file", file)
            addProperty("sha256", "f".repeat(64))
            addProperty("minimumJava", minimumJava)
            add("testedEnvironments", JsonArray().apply { add(testedEnvironment(build, javaRuntime = javaRuntime)) })
        }

    private fun testedEnvironment(
        build: String,
        minecraft: String = "26.3",
        type: String = "paper",
        javaRuntime: String = "25.0.5.1+2-LTS",
    ): JsonObject =
        JsonObject().apply {
            addProperty("minecraftVersion", minecraft)
            addProperty("javaRuntime", javaRuntime)
            add(
                "platform",
                JsonObject().apply {
                    addProperty("type", type)
                    addProperty("version", build)
                },
            )
        }

    private fun assertSelected(
        expected: JsonObject,
        result: SelectionResult,
    ) {
        val update = assertInstanceOf(SelectionResult.Update::class.java, result)
        assertEquals(expected.get("file").asString, update.artifact.file)
    }

    private fun assertAmbiguous(result: SelectionResult) {
        val unavailable = assertInstanceOf(SelectionResult.Unavailable::class.java, result)

        assertTrue(unavailable.reason.contains("Ambiguous artifacts"))
    }

    private fun releaseClient(
        manifest: String = sampleManifest(),
        compatibility: Map<String, PlatformVersionCompatibility> = emptyMap(),
    ): GitHubReleaseClient = releaseClient(listOf(manifest), compatibility)

    private fun releaseClient(
        manifests: List<String>,
        compatibility: Map<String, PlatformVersionCompatibility>,
    ): GitHubReleaseClient {
        val manifestByAssetId = mutableMapOf<Int, String>()
        val releaseListing =
            JsonArray().apply {
                manifests.forEachIndexed { releaseIndex, manifest ->
                    val root = JsonParser.parseString(manifest).asJsonObject
                    val manifestAssetId = (releaseIndex + 1) * 10
                    manifestByAssetId[manifestAssetId] = manifest
                    add(listing(root, manifestAssetId))
                }
            }

        return GitHubReleaseClient(compatibility) { uri: URI ->
            if (uri.path.endsWith("/releases")) {
                releaseListing.toString()
            } else {
                val assetId = uri.path.substringAfterLast('/').toInt()
                requireNotNull(manifestByAssetId[assetId])
            }
        }
    }

    private fun listing(
        root: JsonObject,
        manifestAssetId: Int,
    ): JsonObject {
        val assets =
            JsonArray().apply {
                add(uploadedAsset("sharecontrol-release.json", manifestAssetId))
                root.getAsJsonArray("artifacts").forEachIndexed { index, artifactElement ->
                    val file = artifactElement.asJsonObject.get("file").asString
                    add(uploadedAsset(file, manifestAssetId + index + 1))
                }
            }

        return JsonObject().apply {
            addProperty("tag_name", "v${root.get("version").asString}")
            addProperty("draft", false)
            addProperty("prerelease", false)
            addProperty("body", "<!-- sharecontrol-release-schema: 1 -->")
            add("assets", assets)
        }
    }

    private fun sampleManifest(): String =
        requireNotNull(javaClass.getResource("/ru/h1karo/sharecontrol/updates/manifest-1.2.3.json")).readText()

    private fun uploadedAsset(
        name: String,
        id: Int,
    ): JsonObject =
        JsonObject().apply {
            addProperty("name", name)
            addProperty("state", "uploaded")
            addProperty("size", 1)
            addProperty("id", id)
        }
}
