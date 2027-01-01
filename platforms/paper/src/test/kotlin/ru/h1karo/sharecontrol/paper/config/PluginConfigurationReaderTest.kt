// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial
import ru.h1karo.sharecontrol.messages.LocaleSettings
import ru.h1karo.sharecontrol.paper.config.WorldPolicies.Name
import ru.h1karo.sharecontrol.paper.config.WorldPolicies.Policy
import java.util.Locale

internal class PluginConfigurationReaderTest {
    private val reader = PluginConfigurationReader()

    @Test
    fun defaultsAndCaseInsensitiveWorldOverrideResolveToImmutablePolicies() {
        val snapshot = reader.read(MINIGAME_POLICY)

        assertEquals(MarkedBlockBreakPolicy.PROTECT, snapshot.worlds.resolve("world").markedBlockBreak)
        assertEquals(
            setOf(CreativeBlockMaterial.STONE, CreativeBlockMaterial.OAK_PLANKS),
            snapshot.worlds.resolve("world").creativeMaterials,
        )
        val minigame = snapshot.worlds.resolve("MINIGAME")
        assertEquals(MarkedBlockBreakPolicy.DISMANTLE_WITHOUT_REWARDS, minigame.markedBlockBreak)
        assertEquals(setOf(CreativeBlockMaterial.STONE), snapshot.worlds.resolve("minigame").creativeMaterials)
        assertTrue(snapshot.worlds.creativeAdmissionEnabled)
        assertEquals(ENGLISH_AUTO, snapshot.locales)

        assertThrows(UnsupportedOperationException::class.java) {
            (snapshot.worlds.worldOverrides as MutableMap)["another"] = snapshot.worlds.defaults
        }
        assertThrows(UnsupportedOperationException::class.java) {
            (snapshot.worlds.defaults.creativeMaterials as MutableSet).clear()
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
            snapshot.worlds.defaults.creativeMaterials,
        )
        assertEquals(MarkedBlockBreakPolicy.PROTECT, snapshot.worlds.defaults.markedBlockBreak)
        assertEquals(ENGLISH_AUTO, snapshot.locales)
        assertTrue(snapshot.worlds.admitsCreative("world"))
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
    fun worldOverrideInheritsOmittedSettings() {
        val snapshot = reader.read(INHERITED_MATERIALS)

        assertEquals(MarkedBlockBreakPolicy.PROTECT, snapshot.worlds.resolve("build").markedBlockBreak)
        assertEquals(
            setOf(CreativeBlockMaterial.STONE, CreativeBlockMaterial.GLASS),
            snapshot.worlds.resolve("build").creativeMaterials,
        )
    }

    @Test
    fun worldOverrideCannotExpandMaterialAllowlist() {
        val failure =
            assertThrows(PluginConfigurationException::class.java) {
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
            snapshot.worlds.resolve("creative.plots").markedBlockBreak,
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
    fun unknownPolicyKeyReportsItsPath() {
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
    }

    @Test
    fun unsupportedMaterialReportsItsPath() {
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
    }

    @Test
    fun unsupportedSchemaReportsItsPath() {
        val unsupportedVersion =
            assertInvalid(
                """
                config-version: 2
                defaults: {}
                worlds: {}
                """.trimIndent(),
            )
        assertEquals("config-version", unsupportedVersion.path)
    }

    @Test
    fun caseCollisionReportsTheSecondWorldPath() {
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
    }

    @Test
    fun duplicateWorldKeyReportsDuplicateKey() {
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
    fun malformedYamlReportsItsPath() {
        val malformed = assertInvalid("config-version: [")
        assertEquals("$", malformed.path)
    }

    @Test
    fun quotedVersionReportsItsPath() {
        val wrongVersionType =
            assertInvalid(
                """
                config-version: "1"
                defaults: {}
                worlds: {}
                """.trimIndent(),
            )
        assertEquals("config-version", wrongVersionType.path)
    }

    @Test
    fun malformedExplicitIntegerReportsItsPath() {
        val malformedInteger =
            assertInvalid(
                """
                config-version: !!int invalid
                defaults: {}
                worlds: {}
                """.trimIndent(),
            )
        assertEquals("$", malformedInteger.path)
    }

    @Test
    fun nonStringMaterialReportsItsPath() {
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
    }

    @Test
    fun nullBreakPolicyReportsItsPath() {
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
    }

    @Test
    fun nullWorldOverrideReportsItsPath() {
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
        val recovery = PluginSettingsSnapshot.recovery()

        assertEquals(ENGLISH_AUTO, recovery.locales)
        assertFalse(recovery.updates.backgroundChecks)
        assertFalse(recovery.updates.notifyOnJoin)
        assertFalse(recovery.worlds.creativeAdmissionEnabled)
        assertFalse(recovery.worlds.admitsCreative("any-world"))
        val rules = recovery.worlds.resolve("any-world")
        assertEquals(MarkedBlockBreakPolicy.PROTECT, rules.markedBlockBreak)
        assertTrue(rules.creativeMaterials.isEmpty())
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

        assertTrue(snapshot.worlds.creativeAdmissionEnabled)
        assertTrue(snapshot.worlds.admitsCreative("CREATIVE"))
        assertEquals(
            LocaleSettings(Locale.forLanguageTag("ru"), Locale.ENGLISH, LocaleSettings.Mode.FORCE),
            snapshot.locales,
        )
        assertFalse(snapshot.worlds.admitsCreative("quarry"))
        assertFalse(snapshot.worlds.admitsCreative("overworld"))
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

    @Test
    fun reportsTheFirstInvalidSettingInValidationOrder() {
        val cases =
            listOf(
                "defaults.creative-admission" to
                    "defaults: {creative-admission: 42, marked-block-break: 1}\nworlds: {}",
                "worlds.Zoo.marked-block-break" to
                    "defaults: {}\nworlds: {Zoo: {creative-admission: 42, marked-block-break: 1}}",
                "worlds.zoo" to "defaults: {}\nworlds: {Zoo: {}, zoo: null}",
                "worlds" to "defaults: {}\nworlds: {Zoo: null, 2: {}}",
                "worlds.Zoo" to "defaults: {}\nworlds: {Zoo: null, zoo: {}}",
                "worlds.Zoo.first" to "defaults: {}\nworlds: {Zoo: {first: 7, second: 8}}",
            )
        for ((path, settings) in cases) {
            assertEquals(path, assertInvalid("config-version: 1\n$settings").path, settings)
        }
    }

    @Test
    fun worldPoliciesRetainTheOriginalOrderAndAdmissionWhenSourceMapChanges() {
        val defaults = reader.read(INHERITED_MATERIALS).worlds.defaults
        val rules = reader.read(MINIGAME_POLICY).worlds.defaults
        val inherited = Policy(defaults, admitsCreative = true)
        val overrides = linkedMapOf(Name("Zoo") to Policy(rules, admitsCreative = false), Name("Arena") to inherited)
        val worlds = WorldPolicies.validated(inherited, overrides)

        overrides.clear()

        assertEquals(listOf("Zoo", "Arena"), worlds.worldOverrides.keys.toList())
        assertEquals(rules, worlds.resolve("zoo"))
        assertFalse(worlds.admitsCreative("ZOO"))
        assertTrue(worlds.admitsCreative("arena"))
    }

    private fun assertInvalid(yaml: String): PluginConfigurationException =
        assertThrows(PluginConfigurationException::class.java) { reader.read(yaml) }

    private companion object {
        val INHERITED_MATERIALS =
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
            """.trimIndent()

        val MINIGAME_POLICY =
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
            """.trimIndent()

        val ENGLISH_AUTO =
            LocaleSettings(
                console = Locale.ENGLISH,
                default = Locale.ENGLISH,
                mode = LocaleSettings.Mode.AUTO,
            )
    }
}
