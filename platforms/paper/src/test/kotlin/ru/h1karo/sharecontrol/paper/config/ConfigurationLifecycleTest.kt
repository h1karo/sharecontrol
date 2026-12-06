// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.core.blocks.CreativeBlockMaterial
import ru.h1karo.sharecontrol.core.blocks.MarkedBlockBreakPolicy
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger

internal class ConfigurationLifecycleTest {
    private val state = ConfigurationState()
    private val diagnostics = mutableListOf<String>()
    private val logger =
        Logger.getAnonymousLogger().apply {
            useParentHandlers = false
            addHandler(
                object : Handler() {
                    override fun publish(record: LogRecord) {
                        diagnostics += record.message
                    }

                    override fun flush() = Unit

                    override fun close() = Unit
                },
            )
        }

    @Test
    fun publishesWorldRulesAndLocaleFromOneSnapshot(
        @TempDir directory: Path,
    ) {
        val file = directory.resolve("config.yml")
        val yaml =
            """
            config-version: 1
            defaults: {}
            worlds:
              quarry:
                marked-block-break: dismantle-without-rewards
                creative-materials: [stone]
            server-locale: ru_RU
            """.trimIndent()

        lifecycle(file) { Files.writeString(file, yaml) }.start()

        val settings: PluginSettings = state
        val snapshot = settings.current
        val quarry = snapshot.resolve("quarry")
        assertTrue(snapshot.creativeAdmissionEnabled)
        assertEquals(Locale.forLanguageTag("ru-RU"), snapshot.serverLocale)
        assertEquals(MarkedBlockBreakPolicy.DISMANTLE_WITHOUT_REWARDS, quarry.markedBlockBreak)
        assertEquals(setOf(CreativeBlockMaterial.STONE), quarry.creativeMaterials)
        assertTrue(diagnostics.isEmpty())
    }

    @Test
    fun malformedConfigurationKeepsTheFileAndSelectsRecovery(
        @TempDir directory: Path,
    ) {
        val file = directory.resolve("config.yml")
        val invalidYaml = "config-version: 999"
        Files.writeString(file, invalidYaml)

        lifecycle(file).start()

        val snapshot = state.current
        assertFalse(snapshot.creativeAdmissionEnabled)
        assertEquals(Locale.ENGLISH, snapshot.serverLocale)
        assertEquals(MarkedBlockBreakPolicy.PROTECT, snapshot.resolve("quarry").markedBlockBreak)
        assertTrue(snapshot.resolve("quarry").creativeMaterials.isEmpty())
        assertEquals(invalidYaml, Files.readString(file))
        assertTrue(diagnostics.single().contains("unsupported version 999"))
    }

    @Test
    fun readFailureReportsRecovery(
        @TempDir directory: Path,
    ) {
        val file = directory.resolve("config.yml")

        lifecycle(file).start()

        assertFalse(state.current.creativeAdmissionEnabled)
        assertTrue(diagnostics.single().startsWith("Cannot load config.yml"))
        assertTrue(diagnostics.single().contains("Creative admission is suspended in every world"))
    }

    private fun lifecycle(
        file: Path,
        saveDefaultConfig: () -> Unit = {},
    ): ConfigurationLifecycle =
        ConfigurationLifecycle(
            file = file,
            saveDefaultConfig = saveDefaultConfig,
            reader = WorldPolicyConfigReader(),
            state = state,
            logger = logger,
        )
}
