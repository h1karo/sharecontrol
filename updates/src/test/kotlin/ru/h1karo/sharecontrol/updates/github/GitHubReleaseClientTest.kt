// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.github

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import ru.h1karo.sharecontrol.updates.release.PlatformVersion
import ru.h1karo.sharecontrol.updates.release.SelectionInput
import ru.h1karo.sharecontrol.updates.release.SelectionResult
import java.io.IOException
import java.net.URI

internal class GitHubReleaseClientTest {
    private val input =
        SelectionInput(
            platform = PlatformVersion(type = "paper", version = "265"),
            minecraftVersion = "26.3",
            javaFeature = 25,
            channel = "stable",
            installedVersion = "1.2.2",
        )

    @Test
    fun selectsNewestCompatibleReleaseAndRetainsTestEnvironmentEvidence() {
        val result = clientWith().check(input)
        val update = assertInstanceOf(SelectionResult.Update::class.java, result)

        assertEquals("1.2.3", update.version)
        assertEquals("ShareControl-Paper26.3.jar", update.artifact.file)
        assertEquals(
            PlatformVersion(type = "paper", version = "265"),
            update.artifact.testedEnvironments
                .single()
                .platform,
        )
        assertEquals(
            "25.0.5.1+2-LTS",
            update.artifact.testedEnvironments
                .single()
                .javaRuntime,
        )
        assertEquals(25, update.artifact.minimumJava)
    }

    @Test
    fun reportsNoCompatibleBuildForWrongPlatformMinecraftBuildOrJavaFeature() {
        val requests =
            listOf(
                input.copy(platform = PlatformVersion(type = "fabric", version = "0.17.2")),
                input.copy(minecraftVersion = "26.2"),
                input.copy(platform = PlatformVersion(type = "paper", version = "264")),
                input.copy(javaFeature = 24),
            )

        requests.forEach { request ->
            val result = clientWith().check(request)
            assertEquals(SelectionResult.NoCompatibleBuild, result)
        }
    }

    @Test
    fun supportsJavaAboveTheMinimumAndReturnsNoBuildForAnotherChannel() {
        val java26 = clientWith().check(input.copy(javaFeature = 26))
        val beta = clientWith().check(input.copy(channel = "beta"))

        val update = assertInstanceOf(SelectionResult.Update::class.java, java26)

        assertEquals("1.2.3", update.version)
        assertEquals(SelectionResult.NoCompatibleBuild, beta)
    }

    @Test
    fun ignoresDraftReleasesAndAcceptsAReleaseIdentifiedByItsManifestAsset() {
        val page =
            changedReleases { releases ->
                val draft =
                    releases.first().asJsonObject.deepCopy().apply {
                        addProperty("tag_name", "v1.2.7")
                        addProperty("draft", true)
                    }
                releases.add(draft)

                val manifestOnly = manifestOnlyRelease(releases)
                releases.add(manifestOnly)
            }

        val manifest = manifest("1.2.3").replace("1.2.3", "1.2.6")
        val result =
            clientWith(
                page = page,
                overrides = mapOf(1060L to manifest),
            ).check(input)

        val update = assertInstanceOf(SelectionResult.Update::class.java, result)
        assertEquals("1.2.6", update.version)
    }

    @Test
    fun rejectsMalformedTagsMarkerConflictsAndManifestTagMismatches() {
        val malformedTagPage =
            changedReleases { releases ->
                releaseFor(releases, "v1.2.4").addProperty("tag_name", "v1.2.x")
            }

        val conflictingMarkerPage =
            changedReleases { releases ->
                releaseFor(releases, "v1.2.4").addProperty("body", "<!-- sharecontrol-release-schema: 2 -->")
            }

        val malformedTag = clientWith(malformedTagPage).check(input)
        val markerConflict = clientWith(conflictingMarkerPage).check(input)
        val mismatchedManifest = clientWith(overrides = mapOf(1004L to manifest("1.2.3"))).check(input)

        val invalid = assertInstanceOf(SelectionResult.Unavailable::class.java, malformedTag)
        assertEquals(SelectionResult.Unavailable.Category.INVALID_METADATA, invalid.category)
        assertInstanceOf(IllegalArgumentException::class.java, invalid.cause)
        assertInstanceOf(SelectionResult.Unavailable::class.java, markerConflict)
        assertInstanceOf(SelectionResult.Unavailable::class.java, mismatchedManifest)
    }

    @Test
    fun missingDeclaredJarAndInvalidOptionalAssetDigestMakeSourceUnavailable() {
        val missingJarPage =
            changedReleases { releases ->
                releaseFor(releases, "v1.2.4")
                    .getAsJsonArray("assets")
                    .asList()
                    .removeIf { asset ->
                        asset.asJsonObject.get("name").asString == "ShareControl-Paper26.3.jar"
                    }
            }
        val invalidDigestPage =
            changedReleases { releases ->
                val jar =
                    releaseFor(releases, "v1.2.4")
                        .getAsJsonArray("assets")
                        .first { asset ->
                            asset.asJsonObject.get("name").asString == "ShareControl-Paper26.3.jar"
                        }.asJsonObject
                jar.addProperty("digest", "sha256:not-a-valid-digest")
            }

        val missingJar = clientWith(page = missingJarPage).check(input)
        val invalidDigest = clientWith(page = invalidDigestPage).check(input)

        assertInstanceOf(SelectionResult.Unavailable::class.java, missingJar)
        assertInstanceOf(SelectionResult.Unavailable::class.java, invalidDigest)
    }

    @ParameterizedTest
    @CsvSource(
        "ShareControl-Paper26.3.jar, missing",
        "ShareControl-Paper26.3.jar, null",
        "ShareControl-Paper26.3.jar, starter",
        "sharecontrol-release.json, missing",
        "sharecontrol-release.json, null",
        "sharecontrol-release.json, starter",
    )
    fun incompleteUploadBlocksFallback(
        file: String,
        state: String,
    ) {
        val page =
            changedReleases { releases ->
                val releaseAsset =
                    releaseFor(releases, "v1.2.4")
                        .getAsJsonArray("assets")
                        .single { candidateAsset -> candidateAsset.asJsonObject.get("name").asString == file }
                        .asJsonObject
                when (state) {
                    "missing" -> releaseAsset.remove("state")
                    "null" -> releaseAsset.add("state", JsonNull.INSTANCE)
                    else -> releaseAsset.addProperty("state", state)
                }
            }

        val result = clientWith(page = page).check(input)

        assertInstanceOf(SelectionResult.Unavailable::class.java, result)
    }

    @ParameterizedTest
    @ValueSource(ints = [265, 266])
    fun emptyJarBlocksSelectionAndFallback(serverBuild: Int) {
        val page =
            changedReleases { releases ->
                val jar =
                    releaseFor(releases, "v1.2.4")
                        .getAsJsonArray("assets")
                        .single { releaseAsset ->
                            releaseAsset.asJsonObject.get("name").asString == "ShareControl-Paper26.3.jar"
                        }.asJsonObject
                jar.addProperty("size", 0)
            }

        val request = input.copy(platform = PlatformVersion("paper", serverBuild.toString()))
        val expectedVersion = if (serverBuild == 266) "1.2.4" else "1.2.3"
        val completeReleaseResult = clientWith().check(request)
        val completeRelease = assertInstanceOf(SelectionResult.Update::class.java, completeReleaseResult)

        assertEquals(expectedVersion, completeRelease.version)

        val emptyJarResult = clientWith(page = page).check(request)
        assertInstanceOf(SelectionResult.Unavailable::class.java, emptyJarResult)
    }

    @ParameterizedTest
    @CsvSource("2, 1", "1, 2")
    fun conflictingSchemaFieldsBlockFallback(
        first: Int,
        last: Int,
    ) {
        val field = """"schemaVersion""""
        val json = manifest("1.2.4").replace("$field:1", "$field:$first,$field:$last")
        val result = clientWith(overrides = mapOf(1004L to json)).check(input)

        assertInstanceOf(SelectionResult.Unavailable::class.java, result)
    }

    @Test
    fun duplicateNestedFieldsBlockFallback() {
        val field = """"version":"266""""
        val json = manifest("1.2.4").replace(field, """"version":"265",$field""")
        val result = clientWith(overrides = mapOf(1004L to json)).check(input)

        assertInstanceOf(SelectionResult.Unavailable::class.java, result)
    }

    @ParameterizedTest
    @ValueSource(ints = [265, 266])
    fun placeholderRuntimeBlocksSelectionAndFallback(serverBuild: Int) {
        val json = manifest("1.2.4").replace("25.0.1+8-LTS", "unknown")
        val request = input.copy(platform = PlatformVersion("paper", serverBuild.toString()))
        val result = clientWith(overrides = mapOf(1004L to json)).check(request)

        assertInstanceOf(SelectionResult.Unavailable::class.java, result)
    }

    @Test
    fun listingRequestFailureReturnsUnavailable() {
        val result = GitHubReleaseClient { throw IOException("fixture network failure") }.check(input)

        val unavailable = assertInstanceOf(SelectionResult.Unavailable::class.java, result)
        assertTrue(requireNotNull(unavailable.cause.message).contains("fixture network failure"))
    }

    @Test
    fun completeNewerReleasesCanRequireAnotherPlatformGameOrJavaVersion() {
        val alternatives =
            listOf(
                incompatibleManifest { _, environment ->
                    environment.getAsJsonObject("platform").apply {
                        addProperty("type", "fabric")
                        addProperty("version", "0.17.2")
                    }
                },
                incompatibleManifest { _, environment ->
                    environment.addProperty("minecraftVersion", "26.4")
                },
                incompatibleManifest { artifact, _ ->
                    artifact.addProperty("minimumJava", 26)
                },
            )
        for (incompatible in alternatives) {
            val result = clientWith(overrides = mapOf(1004L to incompatible)).check(input)
            val update = assertInstanceOf(SelectionResult.Update::class.java, result)

            assertEquals("1.2.3", update.version)
        }
    }

    private fun incompatibleManifest(change: (JsonObject, JsonObject) -> Unit): String {
        val root = JsonParser.parseString(manifest("1.2.4")).asJsonObject
        val artifact = root.getAsJsonArray("artifacts").first().asJsonObject
        val environment = artifact.getAsJsonArray("testedEnvironments").first().asJsonObject
        environment.getAsJsonObject("platform").addProperty("version", "265")

        change(artifact, environment)

        return root.toString()
    }

    @Test
    fun compatibleNewerReleaseDoesNotReadBrokenOlderManifest() {
        val compatibleNewer =
            manifest("1.2.4").replace(
                """"version":"266"""",
                """"version":"265"""",
            )
        val requestedAssets = mutableListOf<Long>()
        val client =
            GitHubReleaseClient { uri ->
                if (uri.path.endsWith("/releases")) {
                    resource("releases.json")
                } else {
                    val assetId = uri.path.substringAfterLast('/').toLong()
                    requestedAssets += assetId
                    if (assetId == 1004L) {
                        compatibleNewer
                    } else {
                        "{broken"
                    }
                }
            }

        val result = client.check(input)

        val update = assertInstanceOf(SelectionResult.Update::class.java, result)

        assertEquals("1.2.4", update.version)
        assertEquals(listOf(1004L), requestedAssets)
    }

    @Test
    fun currentAndAheadInstallationsNeverReceiveADowngrade() {
        val current = clientWith().check(input.copy(installedVersion = "1.2.3"))
        val ahead = clientWith().check(input.copy(installedVersion = "1.2.4"))
        val development = clientWith().check(input.copy(installedVersion = "0.0.0-dev"))

        val currentResult = assertInstanceOf(SelectionResult.Current::class.java, current)
        val aheadResult = assertInstanceOf(SelectionResult.Current::class.java, ahead)
        val developmentResult = assertInstanceOf(SelectionResult.Update::class.java, development)

        assertEquals("1.2.3", currentResult.installedVersion)
        assertEquals("1.2.3", aheadResult.compatibleVersion)
        assertEquals("1.2.4", aheadResult.installedVersion)
        assertEquals("1.2.3", developmentResult.version)
    }

    @Test
    fun invalidNewerManifestMakesSourceUnavailableInsteadOfFallingBack() {
        val invalidSchema = manifest("1.2.4").replace("\"schemaVersion\":1", "\"schemaVersion\":99")
        val result = clientWith(overrides = mapOf(1004L to invalidSchema)).check(input)

        assertInstanceOf(SelectionResult.Unavailable::class.java, result)
    }

    @Test
    fun acceptsProductArtifactNamesAndMatchesTheUploadedAsset() {
        val artifacts =
            listOf(
                "ShareControl-Paper.jar",
                "ShareControl-Paper26.3.jar",
                "ShareControl-Fabric0.17.2.jar",
            )

        artifacts.forEach { filename ->
            val result = clientWithArtifact(filename).check(input)
            val update = assertInstanceOf(SelectionResult.Update::class.java, result)

            assertEquals(filename, update.artifact.file)
        }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "../ShareControl-Paper26.3.jar",
            "nested/ShareControl-Paper26.3.jar",
            "nested\\ShareControl-Paper26.3.jar",
            "OtherPlugin-Paper26.3.jar",
            "ShareControl-Paper26.3.jar.sha256",
            "ShareControl-Paper.exe",
        ],
    )
    fun rejectsUnsafeOrUnsupportedArtifactNames(filename: String) {
        val result = clientWithArtifact(filename).check(input)

        assertInstanceOf(SelectionResult.Unavailable::class.java, result)
    }

    @Test
    fun rejectsAnUploadedPaperArtifactWithADigestThatConflictsWithTheManifest() {
        val result =
            clientWithArtifact(
                filename = "ShareControl-Paper26.3.jar",
                uploadedDigest = "sha256:${"0".repeat(64)}",
            ).check(input)

        assertInstanceOf(SelectionResult.Unavailable::class.java, result)
    }

    @Test
    fun brokenDigestAndMalformedJsonAreUnavailable() {
        val wrongDigest = manifest("1.2.4").replace("b".repeat(64), "not-a-sha256")
        val invalidCases = listOf(wrongDigest, "{broken")

        invalidCases.forEach { invalidManifest ->
            val result = clientWith(overrides = mapOf(1004L to invalidManifest)).check(input)

            assertInstanceOf(SelectionResult.Unavailable::class.java, result)
        }
    }

    @Test
    fun markedReleaseWithoutManifestIsUnavailable() {
        val releases = JsonParser.parseString(resource("releases.json")).asJsonArray
        val partial =
            releases.first().asJsonObject.deepCopy().apply {
                addProperty("tag_name", "v1.2.6")
                addProperty("body", "<!-- sharecontrol-release-schema: 1 -->")
                add("assets", JsonArray())
            }
        releases.add(partial)

        val result = clientWith(page = releases.toString()).check(input)

        assertInstanceOf(SelectionResult.Unavailable::class.java, result)
    }

    @Test
    fun malformedManifestIsRejectedByProductionParser() {
        val listing =
            ReleaseParser
                .page(resource("releases.json"))
                .listings
                .first { release -> release.tag == "v1.2.3" }

        assertThrows(IllegalArgumentException::class.java) {
            ReleaseManifestReader.read(listing, "{broken")
        }
    }

    @Test
    fun paginationContinuesAfterFullPageOfHistoricalReleases() {
        val oldReleases = historicalPage()
        val requests = mutableListOf<URI>()
        val client =
            GitHubReleaseClient { uri ->
                requests += uri
                when {
                    uri.path.endsWith("/releases") && uri.rawQuery.endsWith("page=1") -> {
                        oldReleases.toString()
                    }

                    uri.path.endsWith("/releases") && uri.rawQuery.endsWith("page=2") -> {
                        resource("releases.json")
                    }

                    else -> {
                        fixtureManifest(uri)
                    }
                }
            }

        val result = client.check(input)

        val update = assertInstanceOf(SelectionResult.Update::class.java, result)

        assertEquals("1.2.3", update.version)
        assertTrue(requests.any { it.rawQuery.endsWith("page=2") })
    }

    @Test
    fun fullPagesStopAtTheListingLimit() {
        val page = historicalPage().toString()
        var requests = 0
        val client =
            GitHubReleaseClient {
                requests++
                page
            }

        val unavailable = assertInstanceOf(SelectionResult.Unavailable::class.java, client.check(input))
        assertTrue(requireNotNull(unavailable.cause.message).contains("10 page limit"))
        assertEquals(10, requests)
    }

    @Test
    fun incompatibleReleasesStopAtTheManifestLimit() {
        val releases = JsonParser.parseString(resource("releases.json")).asJsonArray
        val release = releaseFor(releases, "v1.2.3")
        val page = JsonArray()
        repeat(26) { page.add(release) }

        var requests = 0
        val client =
            GitHubReleaseClient { uri ->
                if (uri.path.endsWith("/releases")) {
                    page.toString()
                } else {
                    requests++
                    manifest("1.2.3")
                }
            }

        val result = client.check(input.copy(javaFeature = 24))
        val unavailable = assertInstanceOf(SelectionResult.Unavailable::class.java, result)
        assertTrue(requireNotNull(unavailable.cause.message).contains("manifest validation limit"))
        assertEquals(25, requests)
    }

    private fun manifestOnlyRelease(releases: JsonArray): JsonObject {
        val release = releaseFor(releases, "v1.2.3").deepCopy()
        release.addProperty("tag_name", "v1.2.6")
        release.addProperty("body", "")
        for (element in release.getAsJsonArray("assets")) {
            val asset = element.asJsonObject
            val manifest = asset.get("name").asString == "sharecontrol-release.json"
            asset.addProperty("id", if (manifest) 1060 else 2060)
        }

        return release
    }

    private fun historicalPage(): JsonArray {
        val oldReleases = JsonArray()
        val historicalReleases = JsonParser.parseString(resource("releases.json")).asJsonArray
        val historical = releaseFor(historicalReleases, "v2.6.4")
        repeat(100) { index ->
            oldReleases.add(
                historical.deepCopy().apply {
                    addProperty("tag_name", "v2.6.$index")
                },
            )
        }

        return oldReleases
    }

    private fun clientWith(
        page: String = resource("releases.json"),
        overrides: Map<Long, String> = emptyMap(),
    ): GitHubReleaseClient =
        GitHubReleaseClient { uri ->
            if (uri.path.endsWith("/releases")) {
                page
            } else {
                val assetId = uri.path.substringAfterLast('/').toLong()
                overrides[assetId] ?: resource("manifest-${versionFor(assetId)}.json")
            }
        }

    private fun clientWithArtifact(
        filename: String,
        uploadedDigest: String? = null,
    ): GitHubReleaseClient {
        val manifest = JsonParser.parseString(manifest("1.2.3")).asJsonObject
        val artifact = manifest.getAsJsonArray("artifacts").single().asJsonObject
        artifact.addProperty("file", filename)
        val artifactDigest = artifact.get("sha256").asString

        val page =
            changedReleases { releases ->
                val uploadedArtifact =
                    releaseFor(releases, "v1.2.3")
                        .getAsJsonArray("assets")
                        .single { candidate ->
                            candidate.asJsonObject.get("name").asString == "ShareControl-Paper26.3.jar"
                        }.asJsonObject
                uploadedArtifact.addProperty("name", filename)
                uploadedArtifact.addProperty("digest", uploadedDigest ?: "sha256:$artifactDigest")
            }

        return clientWith(
            page = page,
            overrides = mapOf(1003L to manifest.toString()),
        )
    }

    private fun fixtureManifest(uri: URI): String {
        val assetId = uri.path.substringAfterLast('/').toLong()
        return manifest(versionFor(assetId))
    }

    private fun versionFor(assetId: Long): String =
        when (assetId) {
            1002L -> "1.2.2"
            1003L -> "1.2.3"
            1004L -> "1.2.4"
            else -> error("Unexpected fixture asset $assetId")
        }

    private fun manifest(version: String): String {
        val json = resource("manifest-$version.json")
        return JsonParser.parseString(json).toString()
    }

    private fun changedReleases(change: (JsonArray) -> Unit): String =
        JsonParser
            .parseString(resource("releases.json"))
            .asJsonArray
            .apply(change)
            .toString()

    private fun releaseFor(
        releases: JsonArray,
        tag: String,
    ) = releases.first { release -> release.asJsonObject.get("tag_name").asString == tag }.asJsonObject

    private fun resource(name: String): String =
        requireNotNull(javaClass.getResource("/ru/h1karo/sharecontrol/updates/$name")) { "Missing fixture $name" }
            .readText()
}
