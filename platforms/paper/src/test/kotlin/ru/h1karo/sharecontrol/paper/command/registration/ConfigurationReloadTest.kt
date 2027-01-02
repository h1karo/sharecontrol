// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.registration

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
import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.command.CommandsModule
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore
import ru.h1karo.sharecontrol.messages.guice.MessagesModule
import ru.h1karo.sharecontrol.paper.command.BaseMessages
import ru.h1karo.sharecontrol.paper.command.PaperCommands
import ru.h1karo.sharecontrol.paper.command.invocation
import ru.h1karo.sharecontrol.paper.config.runtime.ConfigurationReloadListener
import ru.h1karo.sharecontrol.paper.config.runtime.PaperConfiguration
import ru.h1karo.sharecontrol.paper.config.runtime.ReloadConfiguration
import ru.h1karo.sharecontrol.paper.config.runtime.TestUpdateChange
import ru.h1karo.sharecontrol.paper.config.runtime.UpdateScheduleException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.logging.Logger

internal class ConfigurationReloadTest {
    @Test
    fun successfulReloadActivatesBothSnapshotsAndFailedReloadRetainsThem(
        @TempDir dataDirectory: Path,
    ) {
        val yaml = dataDirectory.resolve("config.yml")
        Files.writeString(yaml, settings(mode = "auto", breakPolicy = "protect"))
        var reloadNotifications = 0
        val injector = createInjector(dataDirectory) { reloadNotifications++ }
        val active = injector.getInstance(PaperConfiguration::class.java)
        active.initialize()
        val root = injector.getInstance(PaperCommands::class.java)
        val spanish = dataDirectory.resolve("locales/es.properties")
        Files.writeString(
            spanish,
            """
            base.version=Versión {version}.
            config.reloaded-with-warnings=Avisos {warnings}
            config.reload-rejected=Error {reason}
            """.trimIndent(),
        )
        Files.writeString(
            yaml,
            settings(
                mode = "force",
                breakPolicy = "dismantle-without-rewards",
                default = "es",
                creativeAdmission = false,
            ),
        )

        val messages = injector.getInstance(MessageService::class.java)
        val allowed = RecordingContext(messages, RELOAD_PERMISSION, "sharecontrol.command.version")
        assertTrue(root.execute(allowed.invocation(), listOf("reload")))
        assertTrue(allowed.replies.last().startsWith("Avisos "))
        assertEquals(1, reloadNotifications)
        val rules = active.current.worlds.resolve("world")
        assertEquals(MarkedBlockBreakPolicy.DISMANTLE_WITHOUT_REWARDS, rules.markedBlockBreak)
        assertFalse(active.current.worlds.admitsCreative("world"))
        assertTrue(root.execute(allowed.invocation(), listOf("version")))
        assertEquals("Versión test-build.", allowed.replies.last())

        val previousSettings = active.current
        val previousMessages = active.snapshot()
        Files.writeString(spanish, "base.version=Cambio {version}.\n")
        Files.writeString(yaml, settings(mode = "forced", breakPolicy = "protect", default = "es"))

        assertTrue(root.execute(allowed.invocation(), listOf("reload")))
        assertTrue(allowed.replies.last().startsWith("Error "))
        assertTrue(allowed.replies.last().contains("locale.mode"))
        assertSame(previousSettings, active.current)
        assertSame(previousMessages, active.snapshot())
        assertFalse(active.current.worlds.admitsCreative("world"))
        assertTrue(root.execute(allowed.invocation(), listOf("version")))
        assertEquals("Versión test-build.", allowed.replies.last())

        Files.writeString(yaml, settings(mode = "force", breakPolicy = "protect", default = "es"))
        val denied = RecordingContext(messages)
        assertTrue(root.execute(denied.invocation(), listOf("reload")))
        assertEquals(listOf(RELOAD_PERMISSION), denied.checkedPermissions)
        assertTrue(denied.replies.single().startsWith("[ShareControl]"))
        assertEquals(1, reloadNotifications)
        assertSame(previousSettings, active.current)
        assertSame(previousMessages, active.snapshot())
    }

    @Test
    fun scheduleRefusalRepliesInThePreviousLanguage(
        @TempDir directory: Path,
    ) {
        val file = directory.resolve("config.yml")
        Files.writeString(file, settings(mode = "auto", breakPolicy = "protect"))
        val injector = createInjector(directory) { error("Rejected reload notified subscribers") }
        val active = injector.getInstance(PaperConfiguration::class.java)
        active.initialize()
        val root = injector.getInstance(PaperCommands::class.java)
        val allowed = RecordingContext(injector.getInstance(MessageService::class.java), RELOAD_PERMISSION)
        val english = directory.resolve("locales/en.properties")
        Files.writeString(english, "config.reload-rejected=New catalog {reason}")

        val observer =
            active.onUpdates { candidate ->
                if (candidate.intervalMinutes == 5) {
                    throw UpdateScheduleException(IllegalStateException("scheduler unavailable"))
                }

                TestUpdateChange {}
            }
        observer.use {
            Files.writeString(file, settings(mode = "auto", breakPolicy = "protect", updateInterval = 5))
            assertTrue(root.execute(allowed.invocation(), listOf("reload")))
            assertTrue(allowed.replies.single().contains("scheduler unavailable"))
            assertTrue(allowed.replies.single().startsWith("Reload rejected:"))
        }
    }

    @Test
    fun profileReloadListenerRunsOnlyAfterTheUpdateIntervalHasBeenApplied(
        @TempDir dataDirectory: Path,
    ) {
        val yaml = dataDirectory.resolve("config.yml")
        Files.writeString(yaml, settings(mode = "auto", breakPolicy = "protect", creativeAdmission = false))
        var activeInterval = 0
        val notifications = mutableListOf<Pair<Boolean, Int>>()
        lateinit var active: PaperConfiguration
        val injector =
            createInjector(dataDirectory) {
                notifications += active.current.worlds.admitsCreative("world") to activeInterval
            }
        active = injector.getInstance(PaperConfiguration::class.java)
        active.initialize()
        val root = injector.getInstance(PaperCommands::class.java)
        val allowed = RecordingContext(injector.getInstance(MessageService::class.java), RELOAD_PERMISSION)

        active.onUpdates { updates -> TestUpdateChange { activeInterval = updates.intervalMinutes } }.use {
            assertEquals(360, activeInterval)
            Files.writeString(yaml, settings(mode = "auto", breakPolicy = "protect", updateInterval = 5))
            assertTrue(root.execute(allowed.invocation(), listOf("reload")))
            assertEquals(listOf(true to 5), notifications)
            val retainedSettings = active.current

            Files.writeString(
                yaml,
                settings(mode = "auto", breakPolicy = "protect", creativeAdmission = false, updateInterval = 0),
            )
            assertTrue(root.execute(allowed.invocation(), listOf("reload")))
            assertTrue(allowed.replies.last().contains("updates.interval-minutes"))
            assertSame(retainedSettings, active.current)
            assertEquals(5, activeInterval)
            assertEquals(listOf(true to 5), notifications)

            Files.writeString(yaml, settings(mode = "auto", breakPolicy = "protect", updateInterval = 10))
            val direct = injector.getInstance(ReloadConfiguration::class.java)
            assertEquals(0, direct.reload())
            assertEquals(listOf(true to 5, true to 10), notifications)
        }
    }

    @Test
    fun eachSubscriberSeesThePublishedPairOnceAfterActivation(
        @TempDir dataDirectory: Path,
    ) {
        val file = dataDirectory.resolve("config.yml")
        Files.writeString(file, settings(mode = "auto", breakPolicy = "protect"))
        val injector = createInjector(dataDirectory) {}
        val active = injector.getInstance(PaperConfiguration::class.java)
        active.initialize()
        val messages = injector.getInstance(MessageService::class.java)

        assertEquals("Installed ShareControl version: 7.", messages.versionText())
        val events = mutableListOf<String>()

        fun subscriber(name: String) =
            ConfigurationReloadListener {
                assertEquals(5, active.current.updates.intervalMinutes)
                assertEquals("New version: 7.", messages.versionText())
                events += name
            }

        val reload = ReloadConfiguration(active, linkedSetOf(subscriber("first"), subscriber("second")))
        active.onUpdates { updates -> TestUpdateChange { events += updates.intervalMinutes.toString() } }.use {
            writeNewIntervalAndTranslation(dataDirectory)
            assertEquals(0, reload.reload())
            assertEquals(listOf("360", "5", "first", "second"), events)
        }
    }

    @Test
    fun subscriberFailureAfterActivationIsNotReportedAsCommandRejection(
        @TempDir directory: Path,
    ) {
        val file = directory.resolve("config.yml")
        Files.writeString(file, settings(mode = "auto", breakPolicy = "protect"))
        val failure = IOException("subscriber unavailable")
        var interval = 0
        lateinit var active: PaperConfiguration
        lateinit var messages: MessageService

        fun assertPublishedPair() {
            assertEquals(5, interval)
            assertEquals(5, active.current.updates.intervalMinutes)
            assertEquals("New version: 7.", messages.versionText())
        }

        val injector =
            createInjector(directory) {
                assertPublishedPair()
                throw failure
            }
        active = injector.getInstance(PaperConfiguration::class.java)
        active.initialize()
        val root = injector.getInstance(PaperCommands::class.java)
        messages = injector.getInstance(MessageService::class.java)
        val allowed = RecordingContext(messages, RELOAD_PERMISSION)

        active.onUpdates { updates -> TestUpdateChange { interval = updates.intervalMinutes } }.use {
            assertEquals(360, interval)
            assertEquals("Installed ShareControl version: 7.", messages.versionText())
            writeNewIntervalAndTranslation(directory)
            val thrown =
                assertThrows(IOException::class.java) {
                    root.execute(allowed.invocation(), listOf("reload"))
                }

            assertSame(failure, thrown)
            assertPublishedPair()
            assertTrue(allowed.replies.isEmpty())
        }
    }

    private fun MessageService.versionText() = resolve(BaseMessages.version("7"), null).plainText()

    private fun writeNewIntervalAndTranslation(directory: Path) {
        val english = directory.resolve("locales/en.properties")
        Files.writeString(english, Files.readString(english).replace("Installed ShareControl version", "New version"))
        val yaml = directory.resolve("config.yml")
        Files.writeString(yaml, settings(mode = "auto", breakPolicy = "protect", updateInterval = 5))
    }

    private fun createInjector(
        dataDirectory: Path,
        listener: ConfigurationReloadListener,
    ): Injector =
        Guice.createInjector(
            CommandsModule(),
            MessagesModule(),
            BaseCommandsModule { "test-build" },
            ConfigCommandsModule(),
            configurationModule(dataDirectory, listener),
        )

    private fun configurationModule(
        dataDirectory: Path,
        listener: ConfigurationReloadListener,
    ): AbstractModule =
        object : AbstractModule() {
            override fun configure() {
                Multibinder
                    .newSetBinder(binder(), ConfigurationReloadListener::class.java)
                    .addBinding()
                    .toInstance(listener)
            }

            @Provides
            @Singleton
            fun configuration(store: MessageCatalogStore): PaperConfiguration =
                PaperConfiguration(dataDirectory, Logger.getAnonymousLogger(), store)

            @Provides
            fun messageSnapshotProvider(configuration: PaperConfiguration): MessageSnapshotProvider = configuration
        }

    private fun settings(
        mode: String,
        breakPolicy: String,
        default: String = "en",
        creativeAdmission: Boolean = true,
        updateInterval: Int = 360,
    ): String =
        """
        config-version: 1
        locale:
          console: en
          default: $default
          mode: $mode
        defaults:
          marked-block-break: $breakPolicy
          creative-admission: $creativeAdmission
        worlds: {}
        updates:
          interval-minutes: $updateInterval
        """.trimIndent()

    private class RecordingContext(
        private val messages: MessageService,
        private vararg val permissions: String,
    ) : CommandContext {
        private val locale: Locale = Locale.ENGLISH
        val checkedPermissions = mutableListOf<String>()
        val replies = mutableListOf<String>()

        override fun checkPermissionAndReportFailure(permission: String): Boolean {
            checkedPermissions += permission
            return permission in permissions
        }

        override fun reply(message: Message) {
            replies += messages.resolve(message, locale).plainText()
        }
    }

    private companion object {
        const val RELOAD_PERMISSION = "sharecontrol.command.reload"
    }
}
