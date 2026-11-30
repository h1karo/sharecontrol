package ru.h1karo.sharecontrol.updates

import com.google.gson.JsonArray
import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.URI

internal class GitHubReleaseClientTest {
    private val input = SelectionInput("paper", "26.3", 265, 25, "stable", "1.2.2")

    @Test
    fun selectsNewestCompatibleReleaseAndRetainsTestEnvironmentEvidence() {
        val result = clientWith().check(input)
        val update = assertInstanceOf(SelectionResult.Update::class.java, result)

        assertEquals("1.2.3", update.version)
        assertEquals("ShareControl-Paper.jar", update.artifact.file)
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
    fun reportsNoCompatibleBuildForWrongPlatformMinecraftBuildOrJavaFeature() {
        val requests =
            listOf(
                input.copy(platform = "fabric"),
                input.copy(minecraftVersion = "26.2"),
                input.copy(paperBuild = 264),
                input.copy(javaFeature = 24),
            )

        requests.forEach { request ->
            assertEquals(SelectionResult.NoCompatibleBuild, clientWith().check(request))
        }
    }

    @Test
    fun supportsJavaAboveTheMinimumAndReturnsNoBuildForAnotherChannel() {
        val java26 = clientWith().check(input.copy(javaFeature = 26))
        val beta = clientWith().check(input.copy(channel = "beta"))

        assertEquals("1.2.3", assertInstanceOf(SelectionResult.Update::class.java, java26).version)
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
                        .first { it.asJsonObject.get("tag_name").asString == "v1.2.3" }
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
        val result = clientWith(page, mapOf(1060L to manifest)).check(input)

        assertEquals("1.2.6", assertInstanceOf(SelectionResult.Update::class.java, result).version)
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
                    .removeIf { it.asJsonObject.get("name").asString == "ShareControl-Paper.jar" }
            }
        val invalidDigestPage =
            changedReleases { releases ->
                val jar =
                    releaseFor(releases, "v1.2.4")
                        .getAsJsonArray("assets")
                        .first { it.asJsonObject.get("name").asString == "ShareControl-Paper.jar" }
                        .asJsonObject
                jar.addProperty("digest", "sha256:not-a-valid-digest")
            }

        assertInstanceOf(SelectionResult.Unavailable::class.java, clientWith(missingJarPage).check(input))
        assertInstanceOf(SelectionResult.Unavailable::class.java, clientWith(invalidDigestPage).check(input))
    }

    @Test
    fun listingRequestFailureReturnsUnavailable() {
        val result = GitHubReleaseClient { throw IOException("fixture network failure") }.check(input)

        val unavailable = assertInstanceOf(SelectionResult.Unavailable::class.java, result)
        assertTrue(unavailable.reason.contains("fixture network failure"))
    }

    @Test
    fun completeNewerReleasesCanRequireAnotherPlatformGameOrJavaVersion() {
        val candidate = manifest("1.2.4").replace("\"paperBuild\":266", "\"paperBuild\":265")
        val alternatives =
            listOf(
                candidate.replace("\"paper\"", "\"fabric\""),
                candidate.replace("\"26.3\"", "\"26.4\""),
                candidate.replace("\"minimumJava\":25", "\"minimumJava\":26"),
            )
        for (incompatible in alternatives) {
            val result = clientWith(overrides = mapOf(1004L to incompatible)).check(input)
            assertEquals("1.2.3", assertInstanceOf(SelectionResult.Update::class.java, result).version)
        }
    }

    @Test
    fun compatibleNewerReleaseDoesNotReadBrokenOlderManifest() {
        val compatibleNewer = manifest("1.2.4").replace("\"paperBuild\":266", "\"paperBuild\":265")
        val requestedAssets = mutableListOf<Long>()
        val client =
            GitHubReleaseClient { uri ->
                if (uri.path.endsWith("/releases")) {
                    resource("releases.json")
                } else {
                    val assetId = uri.path.substringAfterLast('/').toLong()
                    requestedAssets += assetId
                    if (assetId == 1004L) compatibleNewer else "{broken"
                }
            }

        val result = client.check(input)

        assertEquals("1.2.4", assertInstanceOf(SelectionResult.Update::class.java, result).version)
        assertEquals(listOf(1004L), requestedAssets)
    }

    @Test
    fun currentAndAheadInstallationsNeverReceiveADowngrade() {
        val current = clientWith().check(input.copy(installedVersion = "1.2.3"))
        val ahead = clientWith().check(input.copy(installedVersion = "1.2.4"))
        val development = clientWith().check(input.copy(installedVersion = "0.0.0-dev"))

        assertEquals("1.2.3", assertInstanceOf(SelectionResult.Current::class.java, current).version)
        assertEquals("1.2.3", assertInstanceOf(SelectionResult.Current::class.java, ahead).version)
        assertEquals("1.2.3", assertInstanceOf(SelectionResult.Update::class.java, development).version)
    }

    @Test
    fun invalidNewerManifestMakesSourceUnavailableInsteadOfFallingBack() {
        val invalidSchema = manifest("1.2.4").replace("\"schemaVersion\":1", "\"schemaVersion\":99")
        val result = clientWith(overrides = mapOf(1004L to invalidSchema)).check(input)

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
        val listing = ReleaseParser.listings(resource("releases.json")).first { it.tag == "v1.2.3" }

        assertThrows(IllegalArgumentException::class.java) {
            ReleaseParser.manifest(listing, "{broken")
        }
    }

    @Test
    fun paginationContinuesAfterFullPageOfHistoricalReleases() {
        val oldReleases = JsonArray()
        val historical = releaseFor(JsonParser.parseString(resource("releases.json")).asJsonArray, "v2.6.4")
        repeat(100) { index ->
            oldReleases.add(historical.deepCopy().apply { addProperty("tag_name", "v2.6.$index") })
        }
        val requests = mutableListOf<URI>()
        val client =
            GitHubReleaseClient { uri ->
                requests += uri
                when {
                    uri.path.endsWith("/releases") && uri.rawQuery.endsWith("page=1") -> oldReleases.toString()
                    uri.path.endsWith("/releases") && uri.rawQuery.endsWith("page=2") -> resource("releases.json")
                    else -> fixtureManifest(uri)
                }
            }

        val result = client.check(input)

        assertEquals("1.2.3", assertInstanceOf(SelectionResult.Update::class.java, result).version)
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

    private fun fixtureManifest(uri: URI): String = manifest(versionFor(uri.path.substringAfterLast('/').toLong()))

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
    ) = releases.first { it.asJsonObject.get("tag_name").asString == tag }.asJsonObject

    private fun resource(name: String): String =
        requireNotNull(javaClass.getResource("/ru/h1karo/sharecontrol/updates/$name")) { "Missing fixture $name" }
            .readText()
}
