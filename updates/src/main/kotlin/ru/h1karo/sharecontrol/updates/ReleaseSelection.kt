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
        0.takeIf { testedVersion == runningVersion }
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
        release.validatePlatformVersions(platformVersionCompatibility)
        val artifact = release.preferredArtifact(input, versionCompatibility, listing.tag) ?: continue

        return if (version > installed) {
            SelectionResult.Update(release.version, artifact)
        } else {
            SelectionResult.Current(release.version)
        }
    }

    return SelectionResult.NoCompatibleBuild
}

private fun Release.validatePlatformVersions(policies: Map<String, PlatformVersionCompatibility>) {
    for (artifact in artifacts) {
        for (environment in artifact.testedEnvironments) {
            policies[environment.platform.type]?.validateTestedVersion(environment.platform.version)
        }
    }
}

private fun Listing.stableVersion(): ProductVersion {
    require(tag.startsWith("v")) { "Invalid product tag: $tag" }
    val version = ProductVersion.parse(tag.substring(1))
    require(version.stable) { "Stable release has prerelease tag: $tag" }
    return version
}

private fun Release.preferredArtifact(
    input: SelectionInput,
    versionCompatibility: PlatformVersionCompatibility,
    tag: String,
): Artifact? {
    if (channel != input.channel) {
        return null
    }

    val ranked =
        artifacts.mapNotNull { artifact ->
            artifact.rank(input, versionCompatibility)?.let { rank -> artifact to rank }
        }
    val bestRank = ranked.maxOfOrNull { (_, rank) -> rank }
    val best = ranked.filter { (_, rank) -> rank == bestRank }
    require(best.size <= 1) { "Ambiguous artifacts in $tag" }
    return best.singleOrNull()?.first
}

private fun Artifact.rank(
    input: SelectionInput,
    versionCompatibility: PlatformVersionCompatibility,
): Int? {
    if (minimumJava > input.javaFeature) {
        return null
    }

    return testedEnvironments
        .filter { environment ->
            environment.minecraftVersion == input.minecraftVersion && environment.platform.type == input.platform.type
        }.mapNotNull { environment ->
            versionCompatibility.rank(environment.platform.version, input.platform.version)
        }.maxOrNull()
}
