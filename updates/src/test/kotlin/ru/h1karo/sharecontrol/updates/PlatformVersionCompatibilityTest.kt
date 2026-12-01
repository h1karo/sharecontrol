// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.URI

internal class PlatformVersionCompatibilityTest {
    @Test
    fun platformPolicyCanExtendVersionCompatibilityWithoutRelaxingOtherFilters() {
        val input =
            SelectionInput(
                platform = PlatformVersion("paper", "274"),
                minecraftVersion = "26.3",
                javaFeature = 25,
                channel = "stable",
                installedVersion = "0.0.0-dev",
            )
        val numericBuilds =
            PlatformVersionCompatibility { tested, running ->
                val testedBuild = tested.toLongOrNull()
                val runningBuild = running.toLongOrNull()
                testedBuild != null && runningBuild != null && runningBuild >= testedBuild
            }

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
                releaseClient().check(input.copy(platform = PlatformVersion("paper", "265"))),
            ).artifact.file,
        )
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
    fun overlappingPlatformPoliciesFailClosedThroughTheReleaseClient() {
        val root = JsonParser.parseString(sampleManifest()).asJsonObject
        val artifacts = root.getAsJsonArray("artifacts")
        val secondPaperArtifact = artifacts.first().asJsonObject.deepCopy()
        secondPaperArtifact.addProperty("file", "ShareControl-Paper26.3-alt.jar")
        secondPaperArtifact.addProperty("sha256", "f".repeat(64))
        secondPaperArtifact
            .getAsJsonArray("testedEnvironments")
            .first()
            .asJsonObject
            .getAsJsonObject("platform")
            .addProperty("version", "273")
        artifacts.add(secondPaperArtifact)
        val acceptsNewerBuilds =
            PlatformVersionCompatibility { tested, running ->
                tested.toLongOrNull()?.let { testedBuild ->
                    running.toLongOrNull()?.let { runningBuild -> runningBuild >= testedBuild }
                } ?: false
            }

        val result =
            releaseClient(root.toString(), mapOf("paper" to acceptsNewerBuilds)).check(
                SelectionInput(
                    platform = PlatformVersion("paper", "274"),
                    minecraftVersion = "26.3",
                    javaFeature = 25,
                    channel = "stable",
                    installedVersion = "0.0.0-dev",
                ),
            )
        val unavailable = assertInstanceOf(SelectionResult.Unavailable::class.java, result)

        assertTrue(unavailable.reason.contains("Ambiguous artifacts"))
    }

    private fun releaseClient(
        manifest: String = sampleManifest(),
        compatibility: Map<String, PlatformVersionCompatibility> = emptyMap(),
    ): GitHubReleaseClient {
        val root = JsonParser.parseString(manifest).asJsonObject
        val assets =
            JsonArray().apply {
                add(uploadedAsset("sharecontrol-release.json", 1))
                root.getAsJsonArray("artifacts").forEachIndexed { index, artifactElement ->
                    val file = artifactElement.asJsonObject.get("file").asString
                    add(uploadedAsset(file, index + 2))
                }
            }
        val releaseListing =
            JsonArray().apply {
                add(
                    JsonObject().apply {
                        addProperty("tag_name", "v${root.get("version").asString}")
                        addProperty("draft", false)
                        addProperty("prerelease", false)
                        addProperty("body", "<!-- sharecontrol-release-schema: 1 -->")
                        add("assets", assets)
                    },
                )
            }

        return GitHubReleaseClient(compatibility) { uri: URI ->
            if (uri.path.endsWith("/releases")) {
                releaseListing.toString()
            } else {
                manifest
            }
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
