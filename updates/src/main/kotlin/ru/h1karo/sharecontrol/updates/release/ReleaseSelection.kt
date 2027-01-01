// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.release

private val exactPlatformVersionCompatibility =
    PlatformVersionCompatibility { testedVersion, runningVersion ->
        0.takeIf { testedVersion == runningVersion }
    }

/** Validates all tags before requesting manifests in order. Invalid evidence aborts selection. */
internal fun selectRelease(
    input: SelectionInput,
    candidates: List<ReleaseCandidate>,
    platformVersionCompatibility: Map<String, PlatformVersionCompatibility> = emptyMap(),
): SelectionResult {
    val installed = ProductVersion.parse(input.installedVersion)
    val versionCompatibility =
        platformVersionCompatibility[input.platform.type] ?: exactPlatformVersionCompatibility

    for ((version, candidate) in rankedCandidates(candidates)) {
        val release = candidate.readManifest()
        release.validatePlatformVersions(platformVersionCompatibility)
        val artifact = release.preferredArtifact(input, versionCompatibility, candidate.tag) ?: continue

        return if (version > installed) {
            SelectionResult.Update(release.version, artifact)
        } else {
            SelectionResult.Current(installedVersion = input.installedVersion, compatibleVersion = release.version)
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

private fun rankedCandidates(candidates: List<ReleaseCandidate>): List<Pair<ProductVersion, ReleaseCandidate>> {
    val newestFirst = compareByDescending<Pair<ProductVersion, ReleaseCandidate>> { it.first }.thenBy { it.second.tag }
    return candidates.map { candidate -> candidate.stableVersion() to candidate }.sortedWith(newestFirst)
}

private fun ReleaseCandidate.stableVersion(): ProductVersion {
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
