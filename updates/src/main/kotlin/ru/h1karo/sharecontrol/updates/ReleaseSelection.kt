// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

data class PlatformVersion(
    val type: String,
    val version: String,
)

data class TestedEnvironment(
    val minecraftVersion: String,
    val platform: PlatformVersion,
    val javaRuntime: String,
)

class Artifact(
    val file: String,
    val sha256: String,
    val minimumJava: Int,
    testedEnvironments: List<TestedEnvironment>,
) {
    val testedEnvironments: List<TestedEnvironment> = java.util.List.copyOf(testedEnvironments)
}

class Release(
    val version: String,
    val channel: String,
    artifacts: List<Artifact>,
) {
    val artifacts: List<Artifact> = java.util.List.copyOf(artifacts)
}

data class SelectionInput(
    val platform: PlatformVersion,
    val minecraftVersion: String,
    val javaFeature: Int,
    val channel: String,
    val installedVersion: String,
)

private val exactPlatformVersionCompatibility =
    PlatformVersionCompatibility { testedVersion, runningVersion ->
        testedVersion == runningVersion
    }

sealed interface SelectionResult {
    data class Update(
        val version: String,
        val artifact: Artifact,
    ) : SelectionResult

    data class Current(
        val version: String,
    ) : SelectionResult

    data object NoCompatibleBuild : SelectionResult

    data class Unavailable(
        val reason: String,
    ) : SelectionResult
}

internal fun selectRelease(
    input: SelectionInput,
    listings: List<Listing>,
    platformVersionCompatibility: Map<String, PlatformVersionCompatibility> = emptyMap(),
    manifest: (Listing) -> Release,
): SelectionResult {
    val installed = ProductVersion.parse(input.installedVersion)
    val versionCompatibility =
        platformVersionCompatibility[input.platform.type] ?: exactPlatformVersionCompatibility
    val candidates = listings.map { listing -> listing.stableVersion() to listing }
    val newestFirst = compareByDescending<Pair<ProductVersion, Listing>> { it.first }.thenBy { it.second.tag }

    for ((version, listing) in candidates.sortedWith(newestFirst)) {
        val release = manifest(listing)

        val matching =
            release.artifacts.filter {
                release.channel == input.channel && it.matches(input, versionCompatibility)
            }
        require(matching.size <= 1) { "Ambiguous artifacts in ${listing.tag}" }
        val artifact = matching.singleOrNull() ?: continue

        return if (version > installed) {
            SelectionResult.Update(release.version, artifact)
        } else {
            SelectionResult.Current(release.version)
        }
    }

    return SelectionResult.NoCompatibleBuild
}

private fun Listing.stableVersion(): ProductVersion {
    require(tag.startsWith("v")) { "Invalid product tag: $tag" }
    val version = ProductVersion.parse(tag.substring(1))
    require(version.stable) { "Stable release has prerelease tag: $tag" }
    return version
}

private fun Artifact.matches(
    input: SelectionInput,
    versionCompatibility: PlatformVersionCompatibility,
): Boolean {
    if (minimumJava > input.javaFeature) {
        return false
    }

    return testedEnvironments.any { environment ->
        environment.minecraftVersion == input.minecraftVersion &&
            environment.platform.type == input.platform.type &&
            versionCompatibility.matches(environment.platform.version, input.platform.version)
    }
}
