// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import com.google.inject.AbstractModule
import com.google.inject.Guice
import com.google.inject.Injector
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.command.CommandsModule
import ru.h1karo.sharecontrol.command.RootCommand
import ru.h1karo.sharecontrol.core.blocks.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore
import ru.h1karo.sharecontrol.messages.guice.MessagesModule
import ru.h1karo.sharecontrol.paper.config.ConfigurationReloadListener
import ru.h1karo.sharecontrol.paper.config.PaperConfiguration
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
        val root = injector.getInstance(RootCommand::class.java)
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
        assertTrue(root.execute(allowed, listOf("reload")))
        assertTrue(allowed.replies.last().startsWith("Avisos "))
        assertEquals(1, reloadNotifications)
        assertEquals(MarkedBlockBreakPolicy.DISMANTLE_WITHOUT_REWARDS, active.current.resolve("world").markedBlockBreak)
        assertFalse(active.current.admitsCreative("world"))
        assertTrue(root.execute(allowed, listOf("version")))
        assertEquals("Versión test-build.", allowed.replies.last())

        val previousSettings = active.current
        val previousMessages = active.snapshot()
        Files.writeString(spanish, "base.version=Cambio {version}.\n")
        Files.writeString(yaml, settings(mode = "forced", breakPolicy = "protect", default = "es"))

        assertTrue(root.execute(allowed, listOf("reload")))
        assertTrue(allowed.replies.last().startsWith("Error "))
        assertTrue(allowed.replies.last().contains("locale.mode"))
        assertSame(previousSettings, active.current)
        assertSame(previousMessages, active.snapshot())
        assertFalse(active.current.admitsCreative("world"))
        assertTrue(root.execute(allowed, listOf("version")))
        assertEquals("Versión test-build.", allowed.replies.last())

        Files.writeString(yaml, settings(mode = "force", breakPolicy = "protect", default = "es"))
        val denied = RecordingContext(messages)
        assertTrue(root.execute(denied, listOf("reload")))
        assertEquals(listOf(RELOAD_PERMISSION), denied.checkedPermissions)
        assertTrue(denied.replies.single().startsWith("[ShareControl]"))
        assertEquals(1, reloadNotifications)
        assertSame(previousSettings, active.current)
        assertSame(previousMessages, active.snapshot())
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
                notifications += active.current.admitsCreative("world") to activeInterval
            }
        active = injector.getInstance(PaperConfiguration::class.java)
        active.initialize()
        val root = injector.getInstance(RootCommand::class.java)
        val allowed = RecordingContext(injector.getInstance(MessageService::class.java), RELOAD_PERMISSION)

        active.onUpdates { updates -> Runnable { activeInterval = updates.intervalMinutes } }.use {
            assertEquals(360, activeInterval)
            Files.writeString(yaml, settings(mode = "auto", breakPolicy = "protect", updateInterval = 5))
            assertTrue(root.execute(allowed, listOf("reload")))
            assertEquals(listOf(true to 5), notifications)
            val retainedSettings = active.current

            Files.writeString(
                yaml,
                settings(mode = "auto", breakPolicy = "protect", creativeAdmission = false, updateInterval = 0),
            )
            assertTrue(root.execute(allowed, listOf("reload")))
            assertTrue(allowed.replies.last().contains("updates.interval-minutes"))
            assertSame(retainedSettings, active.current)
            assertEquals(5, activeInterval)
            assertEquals(listOf(true to 5), notifications)
        }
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
