package ru.h1karo.sharecontrol.updates

data class TestedEnvironment(
    val minecraftVersion: String,
    val paperBuild: Int,
    val javaRuntime: String,
)

class Artifact(
    val file: String,
    val sha256: String,
    val platform: String,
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
    val platform: String,
    val minecraftVersion: String,
    val paperBuild: Int,
    val javaFeature: Int,
    val channel: String,
    val installedVersion: String,
)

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
    manifest: (Listing) -> Release,
): SelectionResult {
    val installed = ProductVersion.parse(input.installedVersion)
    val ranked =
        listings
            .map { listing ->
                require(listing.tag.startsWith("v")) { "Invalid product tag: ${listing.tag}" }
                val version = ProductVersion.parse(listing.tag.substring(1))
                require(version.stable) { "Stable release has prerelease tag: ${listing.tag}" }
                version to listing
            }.sortedWith(compareByDescending<Pair<ProductVersion, Listing>> { it.first }.thenBy { it.second.tag })

    for ((version, listing) in ranked) {
        val release = manifest(listing)

        val matching = release.artifacts.filter { release.channel == input.channel && it.matches(input) }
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

private fun Artifact.matches(input: SelectionInput): Boolean =
    platform == input.platform &&
        minimumJava <= input.javaFeature &&
        testedEnvironments.any { it.minecraftVersion == input.minecraftVersion && it.paperBuild == input.paperBuild }
