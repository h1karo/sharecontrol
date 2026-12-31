// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config

import com.google.inject.AbstractModule
import com.google.inject.Guice
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.core.blocks.CreativeBlockMaterial
import ru.h1karo.sharecontrol.core.blocks.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore
import ru.h1karo.sharecontrol.messages.guice.MessagesModule
import ru.h1karo.sharecontrol.paper.command.BaseMessages
import ru.h1karo.sharecontrol.updates.UpdateSettings
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger

internal class ConfigurationLifecycleTest {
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
            locale:
              console: ru_RU
            """.trimIndent()

        val configuration = configuration(directory)
        ConfigurationLifecycle({ Files.writeString(file, yaml) }, configuration).start()

        val snapshot = configuration.current
        val quarry = snapshot.resolve("quarry")
        assertTrue(snapshot.creativeAdmissionEnabled)
        assertEquals(Locale.forLanguageTag("ru-RU"), snapshot.locales.console)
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

        val configuration = configuration(directory)
        ConfigurationLifecycle({}, configuration).start()

        val snapshot = configuration.current
        assertFalse(snapshot.creativeAdmissionEnabled)
        assertEquals(Locale.ENGLISH, snapshot.locales.console)
        assertEquals(MarkedBlockBreakPolicy.PROTECT, snapshot.resolve("quarry").markedBlockBreak)
        assertTrue(snapshot.resolve("quarry").creativeMaterials.isEmpty())
        assertEquals(invalidYaml, Files.readString(file))
        assertTrue(diagnostics.single().contains("unsupported version 999"))
    }

    @Test
    fun readFailureReportsRecovery(
        @TempDir directory: Path,
    ) {
        val configuration = configuration(directory)
        ConfigurationLifecycle({}, configuration).start()

        assertFalse(configuration.current.creativeAdmissionEnabled)
        assertTrue(diagnostics.single().startsWith("Cannot load config.yml"))
        assertTrue(diagnostics.single().contains("Creative admission is suspended in every world"))
    }

    @Test
    fun duplicateKeysDuringNorwegianParsingRecoverAtStartupAndRejectReload(
        @TempDir directory: Path,
    ) {
        val file = directory.resolve("config.yml")
        val invalid =
            """
            config-version: 1
            defaults: {}
            worlds: {}
            locale: {console: no, default: {no: 1, 'no': 2}}
            """.trimIndent()
        Files.writeString(file, invalid)
        val active = configuration(directory)
        active.initialize()
        assertFalse(active.current.creativeAdmissionEnabled)
        assertEquals(invalid, Files.readString(file))

        Files.writeString(file, invalid.replace("{no: 1, 'no': 2}", "en"))
        assertTrue(active.reload() is ReloadResult.Applied)
        val settings = active.current
        val messages = active.snapshot()
        assertTrue(settings.creativeAdmissionEnabled)
        assertEquals("no", settings.locales.console.language)

        Files.writeString(file, invalid)
        assertTrue(active.reload() is ReloadResult.Rejected)
        assertSame(settings, active.current)
        assertSame(messages, active.snapshot())
    }

    @Test
    fun updateSettingsReachTheObserverOnlyAfterValidation(
        @TempDir directory: Path,
    ) {
        val active = configuration(directory)
        val file = directory.resolve("config.yml")
        val yaml =
            """
            config-version: 1
            defaults: {}
            worlds: {}

            """.trimIndent()
        Files.writeString(file, yaml)
        active.initialize()
        val original = active.current
        val received = mutableListOf<UpdateSettings>()
        val observer =
            active.onUpdates { candidate ->
                Runnable {
                    assertSame(candidate, active.current.updates)
                    received.add(candidate)
                }
            }
        observer.use {
            val invalid =
                listOf(
                    "interval-minutes: 0",
                    "interval-minutes: 1.5",
                    "background-checks: 'true'",
                    "notify-on-join: null",
                    "extra: true",
                )
            for (bad in invalid) {
                Files.writeString(file, yaml + "updates: {$bad}")
                assertTrue(active.reload() is ReloadResult.Rejected)
                assertSame(original, active.current)
            }

            assertEquals(listOf(UpdateSettings()), received)
            val section = "updates: {background-checks: false, interval-minutes: 1, notify-on-join: false}"
            Files.writeString(file, yaml + section)
            assertTrue(active.reload() is ReloadResult.Applied)
            val expected = UpdateSettings(backgroundChecks = false, intervalMinutes = 1, notifyOnJoin = false)
            assertEquals(expected, received.last())
            assertEquals(received.last(), active.current.updates)
        }

        val previous = active.current
        val messages = active.snapshot()
        val rejecting =
            active.onUpdates { candidate ->
                if (candidate.backgroundChecks) {
                    throw UpdateScheduleException(IllegalStateException("scheduler unavailable"))
                }

                Runnable {}
            }
        rejecting.use {
            Files.writeString(file, yaml)
            assertTrue(active.reload() is ReloadResult.Rejected)
            assertSame(previous, active.current)
            assertSame(messages, active.snapshot())
        }
    }

    private fun configuration(directory: Path): PaperConfiguration {
        val domain =
            object : AbstractModule() {
                override fun configure() {
                    Multibinder
                        .newSetBinder(binder(), MessageDomain::class.java)
                        .addBinding()
                        .toInstance(BaseMessages.domain)
                    bind(MessageSnapshotProvider::class.java).to(PaperConfiguration::class.java)
                }

                @Provides
                @Singleton
                fun configuration(store: MessageCatalogStore) = PaperConfiguration(directory, logger, store)
            }
        return Guice.createInjector(MessagesModule(), domain).getInstance(PaperConfiguration::class.java)
    }
}
