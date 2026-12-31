// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.release

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class ReleaseSelectionTest {
    private val input =
        SelectionInput(
            platform = PlatformVersion(type = "paper", version = "273"),
            minecraftVersion = "26.3",
            javaFeature = 25,
            channel = "stable",
            installedVersion = "3.0.0",
        )

    @Test
    fun equalVersionsUseTagOrderAndStopAtTheFirstMatch() {
        val environment = TestedEnvironment(input.minecraftVersion, input.platform, javaRuntime = "25")
        val environments = mutableListOf(environment)
        val jar =
            Artifact(
                file = "ShareControl-test.jar",
                sha256 = "a".repeat(64),
                minimumJava = 25,
                testedEnvironments = environments,
            )
        val artifacts = mutableListOf(jar)
        val release = Release(version = "3.0.1+a", channel = "stable", artifacts = artifacts)
        environments.clear()
        artifacts.clear()

        val candidates =
            listOf(
                ReleaseCandidate("v3.0.1+b") { error("Lower priority manifest") },
                ReleaseCandidate("v3.0.1+a") { release },
            )
        assertEquals(SelectionResult.Update("3.0.1+a", jar), selectRelease(input, candidates))
    }

    @Test
    fun allTagsMustBeValidBeforeTheFirstManifestRequest() {
        val requests = mutableListOf<String>()
        val candidates =
            listOf("v3.1.0", "v2.0.0-rc.1").map { tag ->
                ReleaseCandidate(tag) {
                    requests.add(tag)
                    Release(version = tag.removePrefix("v"), channel = "stable", artifacts = emptyList())
                }
            }

        assertThrows(IllegalArgumentException::class.java) { selectRelease(input, candidates) }
        assertTrue(requests.isEmpty())
    }
}
