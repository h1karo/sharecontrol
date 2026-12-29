// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.CreativeBlockMaterial
import ru.h1karo.sharecontrol.core.blocks.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.messages.LocaleSettings
import ru.h1karo.sharecontrol.paper.config.WorldPolicyConfigException
import ru.h1karo.sharecontrol.paper.config.WorldPolicyConfigReader
import ru.h1karo.sharecontrol.paper.config.WorldPolicySnapshot
import java.util.Locale

internal class WorldPolicyConfigReaderTest {
    private val reader = WorldPolicyConfigReader()

    @Test
    fun defaultsAndCaseInsensitiveWorldOverrideResolveToImmutablePolicies() {
        val snapshot =
            reader.read(
                """
                config-version: 1
                defaults:
                  marked-block-break: protect
                  creative-materials:
                    - stone
                    - oak_planks
                worlds:
                  minigame:
                    marked-block-break: dismantle-without-rewards
                    creative-materials:
                      - stone
                """.trimIndent(),
            )

        assertEquals(MarkedBlockBreakPolicy.PROTECT, snapshot.resolve("world").markedBlockBreak)
        assertEquals(
            setOf(CreativeBlockMaterial.STONE, CreativeBlockMaterial.OAK_PLANKS),
            snapshot.resolve("world").creativeMaterials,
        )
        assertEquals(MarkedBlockBreakPolicy.DISMANTLE_WITHOUT_REWARDS, snapshot.resolve("MINIGAME").markedBlockBreak)
        assertEquals(setOf(CreativeBlockMaterial.STONE), snapshot.resolve("minigame").creativeMaterials)
        assertTrue(snapshot.creativeAdmissionEnabled)
        assertEquals(ENGLISH_AUTO, snapshot.locales)

        assertThrows(UnsupportedOperationException::class.java) {
            (snapshot.worldOverrides as MutableMap)["another"] = snapshot.defaults
        }
        assertThrows(UnsupportedOperationException::class.java) {
            (snapshot.defaults.creativeMaterials as MutableSet).clear()
        }
    }

    @Test
    fun packagedExampleUsesTheVerifiedDefaultMaterialSet() {
        val example = checkNotNull(javaClass.getResourceAsStream("/config.yml"))
        val snapshot = reader.read(example.bufferedReader().use { it.readText() })

        assertEquals(
            setOf(
                CreativeBlockMaterial.STONE,
                CreativeBlockMaterial.COBBLESTONE,
                CreativeBlockMaterial.OAK_PLANKS,
                CreativeBlockMaterial.BRICKS,
                CreativeBlockMaterial.GLASS,
                CreativeBlockMaterial.SMOOTH_STONE,
            ),
            snapshot.defaults.creativeMaterials,
        )
        assertEquals(MarkedBlockBreakPolicy.PROTECT, snapshot.defaults.markedBlockBreak)
        assertEquals(ENGLISH_AUTO, snapshot.locales)
        assertTrue(snapshot.admitsCreative("world"))
    }

    @Test
    fun localeSettingsAcceptRegionalTagsAndReportMalformedValues() {
        fun settings(
            console: String,
            default: String = "en",
            mode: String = "auto",
        ): String =
            """
            config-version: 1
            defaults: {}
            worlds: {}
            locale:
              console: $console
              default: $default
              mode: $mode
            """.trimIndent()

        val forced = reader.read(settings(console = "ru_RU", default = "no", mode = "force"))
        val norwegian = Locale.forLanguageTag("no")
        assertEquals(
            LocaleSettings(Locale.forLanguageTag("ru-RU"), norwegian, LocaleSettings.Mode.FORCE),
            forced.locales,
        )
        assertEquals(norwegian, reader.read(settings("'no'")).locales.console)
        assertEquals(norwegian, reader.read(settings("no")).locales.console)
        assertEquals("locale.console", assertInvalid(settings("ru--RU")).path)
        assertEquals("locale.console", assertInvalid(settings("42")).path)
        assertEquals("locale.console", assertInvalid(settings("!!bool no")).path)
        assertEquals("locale.console", assertInvalid(settings("true")).path)
        assertEquals("locale.default", assertInvalid(settings(console = "en", default = "false")).path)
        assertEquals("locale.mode", assertInvalid(settings(console = "en", mode = "forced")).path)
        assertEquals("locale.mode", assertInvalid(settings(console = "en", mode = "null")).path)
    }

    @Test
    fun worldOverrideInheritsOmittedSettingsAndCannotExpandMaterialAllowlist() {
        val snapshot =
            reader.read(
                """
                config-version: 1
                defaults:
                  marked-block-break: dismantle-without-rewards
                  creative-materials:
                    - stone
                    - glass
                worlds:
                  build:
                    marked-block-break: protect
                """.trimIndent(),
            )

        assertEquals(MarkedBlockBreakPolicy.PROTECT, snapshot.resolve("build").markedBlockBreak)
        assertEquals(
            setOf(CreativeBlockMaterial.STONE, CreativeBlockMaterial.GLASS),
            snapshot.resolve("build").creativeMaterials,
        )

        val failure =
            assertThrows(WorldPolicyConfigException::class.java) {
                reader.read(
                    """
                    config-version: 1
                    defaults:
                      creative-materials: [stone]
                    worlds:
                      build:
                        creative-materials: [stone, glass]
                    """.trimIndent(),
                )
            }
        assertEquals("worlds.build.creative-materials", failure.path)
    }

    @Test
    fun dottedWorldNamesStayLiteralAndAreQuotedInErrorPaths() {
        val snapshot =
            reader.read(
                """
                config-version: 1
                defaults: {}
                worlds:
                  "creative.plots":
                    marked-block-break: dismantle-without-rewards
                """.trimIndent(),
            )

        assertEquals(
            MarkedBlockBreakPolicy.DISMANTLE_WITHOUT_REWARDS,
            snapshot.resolve("creative.plots").markedBlockBreak,
        )

        val failure =
            assertInvalid(
                """
                config-version: 1
                defaults: {}
                worlds:
                  "creative.plots":
                    marked-block-break: invalid
                """.trimIndent(),
            )
        assertEquals("worlds[\"creative.plots\"].marked-block-break", failure.path)
    }

    @Test
    fun unknownKeysUnsupportedVersionsAndAmbiguousWorldNamesHaveCorrectablePaths() {
        val unknownKey =
            assertInvalid(
                """
                config-version: 1
                defaults:
                  marked-block-break: protect
                  creative-materials: [stone]
                  break-policy: protect
                worlds: {}
                """.trimIndent(),
            )
        assertEquals("defaults.break-policy", unknownKey.path)

        val unknownMaterial =
            assertInvalid(
                """
                config-version: 1
                defaults:
                  creative-materials: [chest]
                worlds: {}
                """.trimIndent(),
            )
        assertEquals("defaults.creative-materials[0]", unknownMaterial.path)

        val unsupportedVersion =
            assertInvalid(
                """
                config-version: 2
                defaults: {}
                worlds: {}
                """.trimIndent(),
            )
        assertEquals("config-version", unsupportedVersion.path)

        val ambiguousName =
            assertInvalid(
                """
                config-version: 1
                defaults: {}
                worlds:
                  Build: {}
                  build: {}
                """.trimIndent(),
            )
        assertEquals("worlds.build", ambiguousName.path)

        val duplicateKey =
            assertInvalid(
                """
                config-version: 1
                defaults: {}
                worlds:
                  build: {}
                  build: {}
                """.trimIndent(),
            )
        assertTrue(duplicateKey.message.orEmpty().contains("duplicate key"))
    }

    @Test
    fun malformedYamlAndWrongValueTypesAreReportedAsConfigurationErrors() {
        val malformed = assertInvalid("config-version: [")
        assertEquals("$", malformed.path)

        val wrongVersionType =
            assertInvalid(
                """
                config-version: "1"
                defaults: {}
                worlds: {}
                """.trimIndent(),
            )
        assertEquals("config-version", wrongVersionType.path)

        val malformedInteger =
            assertInvalid(
                """
                config-version: !!int invalid
                defaults: {}
                worlds: {}
                """.trimIndent(),
            )
        assertEquals("$", malformedInteger.path)

        val wrongMaterialType =
            assertInvalid(
                """
                config-version: 1
                defaults:
                  creative-materials: [stone, 4]
                worlds: {}
                """.trimIndent(),
            )
        assertEquals("defaults.creative-materials[1]", wrongMaterialType.path)

        val nullPolicy =
            assertInvalid(
                """
                config-version: 1
                defaults: {}
                worlds:
                  build:
                    marked-block-break: null
                """.trimIndent(),
            )
        assertEquals("worlds.build.marked-block-break", nullPolicy.path)

        val nullWorldOverride =
            assertInvalid(
                """
                config-version: 1
                defaults: {}
                worlds:
                  build: null
                """.trimIndent(),
            )
        assertEquals("worlds.build", nullWorldOverride.path)
    }

    @Test
    fun wrongPolicyCollectionsAreReportedWithoutRenderingTheirContents() {
        val wrongValues =
            listOf(
                "[list-diagnostic-content]" to "list-diagnostic-content",
                "{key: map-diagnostic-content}" to "map-diagnostic-content",
            )

        for ((yamlValue, diagnosticContent) in wrongValues) {
            val failure =
                assertInvalid(
                    """
                    config-version: 1
                    defaults:
                      marked-block-break: $yamlValue
                    worlds: {}
                    """.trimIndent(),
                )

            assertEquals("defaults.marked-block-break", failure.path)
            assertTrue(failure.message.orEmpty().contains("expected a string"))
            assertFalse(failure.message.orEmpty().contains(diagnosticContent))
        }
    }

    @Test
    fun recoverySnapshotProtectsMarksAndSuspendsCreativeAdmission() {
        val recovery = WorldPolicySnapshot.recovery()

        assertFalse(recovery.creativeAdmissionEnabled)
        assertFalse(recovery.admitsCreative("any-world"))
        assertEquals(MarkedBlockBreakPolicy.PROTECT, recovery.resolve("any-world").markedBlockBreak)
        assertTrue(recovery.resolve("any-world").creativeMaterials.isEmpty())
    }

    @Test
    fun creativeAdmissionInheritsDefaultsAndResolvesWorldNamesIgnoringCase() {
        val snapshot =
            reader.read(
                """
                config-version: 1
                locale:
                  console: ru
                  default: en
                  mode: force
                defaults:
                  creative-admission: false
                worlds:
                  creative:
                    creative-admission: true
                  quarry: {}
                """.trimIndent(),
            )

        assertTrue(snapshot.creativeAdmissionEnabled)
        assertTrue(snapshot.admitsCreative("CREATIVE"))
        assertEquals(
            LocaleSettings(Locale.forLanguageTag("ru"), Locale.ENGLISH, LocaleSettings.Mode.FORCE),
            snapshot.locales,
        )
        assertFalse(snapshot.admitsCreative("quarry"))
        assertFalse(snapshot.admitsCreative("overworld"))
    }

    @Test
    fun creativeAdmissionRequiresABoolean() {
        val failure =
            assertInvalid(
                """
                config-version: 1
                defaults: {}
                worlds:
                  quarry:
                    creative-admission: "false"
                """.trimIndent(),
            )

        assertEquals("worlds.quarry.creative-admission", failure.path)
    }

    private fun assertInvalid(yaml: String): WorldPolicyConfigException =
        assertThrows(WorldPolicyConfigException::class.java) { reader.read(yaml) }

    private companion object {
        val ENGLISH_AUTO =
            LocaleSettings(
                console = Locale.ENGLISH,
                default = Locale.ENGLISH,
                mode = LocaleSettings.Mode.AUTO,
            )
    }
}
