// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config.runtime

import com.google.inject.AbstractModule
import com.google.inject.Guice
import com.google.inject.Injector
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore
import ru.h1karo.sharecontrol.messages.guice.MessagesModule
import ru.h1karo.sharecontrol.paper.command.BaseMessages
import ru.h1karo.sharecontrol.paper.config.PluginConfigurationException
import ru.h1karo.sharecontrol.paper.config.runtime.ReloadConfiguration.RejectedException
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
        val quarry = snapshot.worlds.resolve("quarry")
        assertTrue(snapshot.worlds.creativeAdmissionEnabled)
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
        assertFalse(snapshot.worlds.creativeAdmissionEnabled)
        assertEquals(Locale.ENGLISH, snapshot.locales.console)
        val rules = snapshot.worlds.resolve("quarry")
        assertEquals(MarkedBlockBreakPolicy.PROTECT, rules.markedBlockBreak)
        assertTrue(rules.creativeMaterials.isEmpty())
        assertEquals(invalidYaml, Files.readString(file))
        assertTrue(diagnostics.single().contains("unsupported version 999"))
    }

    @Test
    fun readFailureReportsRecovery(
        @TempDir directory: Path,
    ) {
        val configuration = configuration(directory)
        ConfigurationLifecycle({}, configuration).start()

        assertFalse(configuration.current.worlds.creativeAdmissionEnabled)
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
        val reload = ReloadConfiguration(active, emptySet())
        active.initialize()
        assertFalse(active.current.worlds.creativeAdmissionEnabled)
        assertEquals(invalid, Files.readString(file))

        Files.writeString(file, invalid.replace("{no: 1, 'no': 2}", "en"))
        val warnings = reload.reload()
        val settings = active.current
        val messages = active.snapshot()
        assertTrue(settings.worlds.creativeAdmissionEnabled)
        assertEquals("no", settings.locales.console.language)
        assertEquals(1, warnings)
        assertEquals(messages.diagnostics.size, warnings)

        Files.writeString(file, invalid)
        assertThrows(RejectedException::class.java) { reload.reload() }
        assertSame(settings, active.current)
        assertSame(messages, active.snapshot())
    }

    @Test
    fun invalidUpdatesKeepTheOriginalSettingsAndSkipPreparation(
        @TempDir directory: Path,
    ) {
        val file = directory.resolve("config.yml")
        Files.writeString(file, BASE)
        val active = configuration(directory)
        active.initialize()
        val reload = ReloadConfiguration(active, emptySet())
        val original = active.current
        val prepared = mutableListOf<UpdateSettings>()
        val observer =
            active.onUpdates { candidate ->
                prepared += candidate
                TestUpdateChange {}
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
                Files.writeString(file, BASE + "updates: {$bad}")
                val failure = assertThrows(RejectedException::class.java) { reload.reload() }
                assertTrue(failure.cause is PluginConfigurationException)
                assertTrue(failure.detail.startsWith("updates."))
                assertSame(original, active.current)
            }

            assertEquals(listOf(UpdateSettings()), prepared)
            assertEquals(invalid.size, diagnostics.size)
        }
    }

    @Test
    fun validUpdatesActivateExactlyOnceAfterPublication(
        @TempDir directory: Path,
    ) {
        val active = configuration(directory)
        val reload = ReloadConfiguration(active, emptySet())
        val file = directory.resolve("config.yml")
        Files.writeString(file, BASE)
        active.initialize()
        val received = mutableListOf<UpdateSettings>()
        val observer =
            active.onUpdates { candidate ->
                TestUpdateChange {
                    assertSame(candidate, active.current.updates)
                    received.add(candidate)
                }
            }
        observer.use {
            assertEquals(listOf(UpdateSettings()), received)
            val section = "updates: {background-checks: false, interval-minutes: 1, notify-on-join: false}"
            Files.writeString(file, BASE + section)
            assertEquals(0, reload.reload())
            val expected = UpdateSettings(backgroundChecks = false, intervalMinutes = 1, notifyOnJoin = false)
            assertEquals(listOf(UpdateSettings(), expected), received)
            assertEquals(received.last(), active.current.updates)
        }
    }

    @Test
    fun failedSchedulePreparationKeepsBothSnapshotsAndSkipsSubscribers(
        @TempDir directory: Path,
    ) {
        val file = directory.resolve("config.yml")
        val section = "updates: {background-checks: false, interval-minutes: 1, notify-on-join: false}"
        Files.writeString(file, BASE + section)
        val active = configuration(directory)
        active.initialize()
        var notifications = 0
        val reload = ReloadConfiguration(active, setOf(ConfigurationReloadListener { notifications++ }))
        val previous = active.current
        val messages = active.snapshot()
        val failure = UpdateScheduleException(IllegalStateException("scheduler unavailable"))
        val rejecting =
            active.onUpdates { candidate ->
                if (candidate.backgroundChecks) {
                    throw failure
                }

                TestUpdateChange {}
            }
        rejecting.use {
            Files.writeString(file, BASE)
            val rejection = assertThrows(RejectedException::class.java) { reload.reload() }
            assertSame(failure, rejection.cause)
            assertEquals(failure.message, rejection.detail)
            assertTrue(diagnostics.single().contains(rejection.detail))
            assertSame(previous, active.current)
            assertSame(messages, active.snapshot())
            assertEquals(0, notifications)
        }
    }

    @Test
    fun activationFailurePropagatesAfterPublicationAndBeforeNotification(
        @TempDir directory: Path,
    ) {
        val file = directory.resolve("config.yml")
        Files.writeString(file, BASE)
        val injector = configurationInjector(directory)
        val active = injector.getInstance(PaperConfiguration::class.java)
        active.initialize()
        val messages = injector.getInstance(MessageService::class.java)

        fun version() = messages.resolve(BaseMessages.version("7"), null).plainText()

        assertEquals("Installed ShareControl version: 7.", version())
        var notifications = 0
        val reload = ReloadConfiguration(active, setOf(ConfigurationReloadListener { notifications++ }))
        val failure = UpdateScheduleException(IllegalStateException("activation failed"))

        val observer =
            active.onUpdates { settings ->
                TestUpdateChange {
                    if (settings.intervalMinutes == 5) {
                        throw failure
                    }
                }
            }
        observer.use {
            Files.writeString(file, BASE + "locale: {console: ru}\nupdates: {interval-minutes: 5}")
            assertSame(failure, assertThrows(UpdateScheduleException::class.java) { reload.reload() })
            assertEquals(5, active.current.updates.intervalMinutes)
            assertEquals("Установленная версия ShareControl: 7.", version())
            assertEquals(0, notifications)
        }
    }

    @Test
    fun diagnosticFailureLeavesTheActivatedScheduleAndAllowsLaterReload(
        @TempDir directory: Path,
    ) {
        val file = directory.resolve("config.yml")
        Files.writeString(file, BASE)
        val active = configuration(directory)
        active.initialize()
        val reload = ReloadConfiguration(active, emptySet())
        val failure = IllegalStateException("warning failed")
        val intervals = mutableListOf<Int>()

        val observer =
            active.onUpdates { candidate ->
                TestUpdateChange {
                    assertThrows(IllegalStateException::class.java) { reload.reload() }
                    intervals += candidate.intervalMinutes
                }
            }
        observer.use {
            Files.writeString(file, BASE + "locale: {console: zz}\nupdates: {interval-minutes: 5}")
            logger.filter = java.util.logging.Filter { throw failure }
            assertSame(failure, assertThrows(IllegalStateException::class.java) { reload.reload() })
            assertEquals(5, active.current.updates.intervalMinutes)
            assertEquals(listOf(360, 5), intervals)

            logger.filter = null
            Files.writeString(file, BASE)
            assertEquals(0, reload.reload())
            assertEquals(listOf(360, 5, 360), intervals)
        }
    }

    private fun configuration(directory: Path): PaperConfiguration =
        configurationInjector(directory).getInstance(PaperConfiguration::class.java)

    private fun configurationInjector(directory: Path): Injector {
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
        return Guice.createInjector(MessagesModule(), domain)
    }

    private companion object {
        val BASE =
            """
            config-version: 1
            defaults: {}
            worlds: {}

            """.trimIndent()
    }
}
