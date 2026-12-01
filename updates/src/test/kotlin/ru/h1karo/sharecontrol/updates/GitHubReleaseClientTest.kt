// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

internal class GitHubReleaseClientTest {
    private val input =
        SelectionInput(
            platform = "paper",
            minecraftVersion = "26.3",
            paperBuild = 265,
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
            265,
            update.artifact.testedEnvironments
                .single()
                .paperBuild,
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
    fun generatedReleaseManifestSelectsTheVerifiedPaperJar() {
        val manifestPath = System.getenv("SHARECONTROL_RELEASE_MANIFEST")
        assumeTrue(manifestPath != null)
        val manifest = Path.of(requireNotNull(manifestPath))
        val jar = Path.of(requireNotNull(System.getenv("SHARECONTROL_RELEASE_JAR")))
        val evidencePath = Path.of(requireNotNull(System.getenv("SHARECONTROL_RELEASE_EVIDENCE")))
        val evidence = JsonParser.parseString(Files.readString(evidencePath)).asJsonObject
        val version = evidence.get("version").asString
        val build = evidence.get("paperBuild").asInt
        val assets = JsonArray()
        assets.add(uploadedFile(manifest, 1))
        assets.add(uploadedFile(jar, 2))

        val listing = Listing("v$version", "<!-- sharecontrol-release-schema: 1 -->", assets)
        val result =
            selectRelease(input.copy(paperBuild = build, installedVersion = "0.0.0-dev"), listOf(listing)) {
                ReleaseParser.manifest(it, Files.readString(manifest))
            }
        val update = assertInstanceOf(SelectionResult.Update::class.java, result)
        val artifact = update.artifact
        val environment = artifact.testedEnvironments.single()

        assertEquals(version, update.version)
        assertEquals(jar.fileName.toString(), artifact.file)
        assertEquals(evidence.get("file").asString, artifact.file)
        assertEquals(evidence.get("sha256").asString, artifact.sha256)
        assertEquals(25, artifact.minimumJava)
        assertEquals(evidence.get("minecraftVersion").asString, environment.minecraftVersion)
        assertEquals(build, environment.paperBuild)
        assertEquals(evidence.get("javaRuntime").asString, environment.javaRuntime)
    }

    private fun uploadedFile(
        path: Path,
        id: Long,
    ): JsonObject {
        val bytes = Files.readAllBytes(path)
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
        return JsonObject().apply {
            addProperty("name", path.fileName.toString())
            addProperty("id", id)
            addProperty("size", bytes.size)
            addProperty("state", "uploaded")
            addProperty("digest", "sha256:$digest")
        }
    }

    @Test
    fun reportsNoCompatibleBuildForWrongPlatformMinecraftBuildOrJavaFeature() {
        val requests =
            listOf(
                input.copy(platform = "fabric"),
                input.copy(minecraftVersion = "26.2"),
                input.copy(paperBuild = 264),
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

                val manifestOnly =
                    releases
                        .first { release -> release.asJsonObject.get("tag_name").asString == "v1.2.3" }
                        .asJsonObject
                        .deepCopy()
                        .apply {
                            addProperty("tag_name", "v1.2.6")
                            addProperty("body", "")
                            getAsJsonArray("assets").forEach { asset ->
                                if (asset.asJsonObject.get("name").asString == "sharecontrol-release.json") {
                                    asset.asJsonObject.addProperty("id", 1060)
                                } else {
                                    asset.asJsonObject.addProperty("id", 2060)
                                }
                            }
                        }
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

        assertInstanceOf(SelectionResult.Unavailable::class.java, malformedTag)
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

        val request = input.copy(paperBuild = serverBuild)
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
        val field = "\"schemaVersion\""
        val json = manifest("1.2.4").replace("$field:1", "$field:$first,$field:$last")
        val result = clientWith(overrides = mapOf(1004L to json)).check(input)

        assertInstanceOf(SelectionResult.Unavailable::class.java, result)
    }

    @Test
    fun duplicateNestedFieldsBlockFallback() {
        val field = "\"paperBuild\""
        val json = manifest("1.2.4").replace("$field:266", "$field:265,$field:266")
        val result = clientWith(overrides = mapOf(1004L to json)).check(input)

        assertInstanceOf(SelectionResult.Unavailable::class.java, result)
    }

    @ParameterizedTest
    @ValueSource(ints = [265, 266])
    fun placeholderRuntimeBlocksSelectionAndFallback(serverBuild: Int) {
        val json = manifest("1.2.4").replace("25.0.1+8-LTS", "unknown")
        val request = input.copy(paperBuild = serverBuild)
        val result = clientWith(overrides = mapOf(1004L to json)).check(request)

        assertInstanceOf(SelectionResult.Unavailable::class.java, result)
    }

    @Test
    fun listingRequestFailureReturnsUnavailable() {
        val result = GitHubReleaseClient { throw IOException("fixture network failure") }.check(input)

        val unavailable = assertInstanceOf(SelectionResult.Unavailable::class.java, result)
        assertTrue(unavailable.reason.contains("fixture network failure"))
    }

    @Test
    fun completeNewerReleasesCanRequireAnotherPlatformGameOrJavaVersion() {
        val candidate =
            manifest("1.2.4").replace(
                "\"paperBuild\":266",
                "\"paperBuild\":265",
            )
        val alternatives =
            listOf(
                candidate.replace("\"paper\"", "\"fabric\""),
                candidate.replace("\"26.3\"", "\"26.4\""),
                candidate.replace("\"minimumJava\":25", "\"minimumJava\":26"),
            )
        for (incompatible in alternatives) {
            val result = clientWith(overrides = mapOf(1004L to incompatible)).check(input)
            val update = assertInstanceOf(SelectionResult.Update::class.java, result)

            assertEquals("1.2.3", update.version)
        }
    }

    @Test
    fun compatibleNewerReleaseDoesNotReadBrokenOlderManifest() {
        val compatibleNewer =
            manifest("1.2.4").replace(
                "\"paperBuild\":266",
                "\"paperBuild\":265",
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

        assertEquals("1.2.3", currentResult.version)
        assertEquals("1.2.3", aheadResult.version)
        assertEquals("1.2.3", developmentResult.version)
    }

    @Test
    fun invalidNewerManifestMakesSourceUnavailableInsteadOfFallingBack() {
        val invalidSchema = manifest("1.2.4").replace("\"schemaVersion\":1", "\"schemaVersion\":99")
        val result = clientWith(overrides = mapOf(1004L to invalidSchema)).check(input)

        assertInstanceOf(SelectionResult.Unavailable::class.java, result)
    }

    @Test
    fun acceptsProductPaperArtifactNamesAndMatchesTheUploadedAsset() {
        val artifacts =
            listOf(
                "ShareControl-Paper.jar",
                "ShareControl-Paper26.3.jar",
                "ShareControl-Paper27.0.1.jar",
            )

        artifacts.forEach { filename ->
            val result = clientWithPaperArtifact(filename).check(input)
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
    fun rejectsUnsafeOrUnsupportedPaperArtifactNames(filename: String) {
        val result = clientWithPaperArtifact(filename).check(input)

        assertInstanceOf(SelectionResult.Unavailable::class.java, result)
    }

    @Test
    fun rejectsAnUploadedPaperArtifactWithADigestThatConflictsWithTheManifest() {
        val result =
            clientWithPaperArtifact(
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
                .listings(resource("releases.json"))
                .first { release -> release.tag == "v1.2.3" }

        assertThrows(IllegalArgumentException::class.java) {
            ReleaseParser.manifest(listing, "{broken")
        }
    }

    @Test
    fun paginationContinuesAfterFullPageOfHistoricalReleases() {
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

    private fun clientWithPaperArtifact(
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
