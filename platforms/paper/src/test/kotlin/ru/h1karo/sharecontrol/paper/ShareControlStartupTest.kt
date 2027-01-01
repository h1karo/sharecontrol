// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import com.google.inject.AbstractModule
import com.google.inject.Guice
import com.google.inject.Inject
import com.google.inject.Injector
import com.google.inject.Provides
import com.google.inject.ProvisionException
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import com.google.inject.multibindings.ProvidesIntoMap
import com.google.inject.multibindings.StringMapKey
import com.google.inject.util.Modules
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import ru.h1karo.sharecontrol.command.CommandBranch
import ru.h1karo.sharecontrol.command.CommandsModule
import ru.h1karo.sharecontrol.command.RootCommand
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.blocks.policy.BlockPermissions
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore
import ru.h1karo.sharecontrol.messages.guice.MessagesModule
import ru.h1karo.sharecontrol.messages.maintenance.LocaleMaintenance
import ru.h1karo.sharecontrol.messages.maintenance.LocaleStartupCompletion
import ru.h1karo.sharecontrol.paper.access.AccessModule
import ru.h1karo.sharecontrol.paper.access.PermissionRegistrar
import ru.h1karo.sharecontrol.paper.command.BaseMessages
import ru.h1karo.sharecontrol.paper.command.PaperCommands
import ru.h1karo.sharecontrol.paper.command.registration.PaperCommandRegistrationLifecycle
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.config.runtime.ConfigurationLifecycle
import ru.h1karo.sharecontrol.paper.config.runtime.ConfigurationModule
import ru.h1karo.sharecontrol.paper.config.runtime.PaperConfiguration
import ru.h1karo.sharecontrol.paper.lifecycle.PaperStartup
import ru.h1karo.sharecontrol.runtime.LifecycleComponent
import ru.h1karo.sharecontrol.runtime.PluginRuntime
import ru.h1karo.sharecontrol.runtime.RuntimeModule
import ru.h1karo.sharecontrol.runtime.StartupCompletion
import ru.h1karo.sharecontrol.runtime.StartupStage
import ru.h1karo.sharecontrol.runtime.bindLifecycle
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.Locale
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

internal class ShareControlStartupTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun recordsHistoryOnceAfterPublicationAndLeavesUnchangedHistoryAloneOnNextEnablement() {
        val history = directory.resolve("locale-history.properties")
        val probe = StartupProbe()
        val injector = injector(probe, BaseMessages.domain)
        val runtime = injector.getInstance(PluginRuntime::class.java)
        assertTrue(probe.events.isEmpty())

        injector.enable()
        assertEquals(listOf("load", "assemble", "register", "attach", "expose", "started"), probe.events)
        assertSame(injector.getInstance(PaperCommands::class.java), probe.exposedCommand)
        assertEquals(setOf("instrumented"), probe.exposedCommand?.branchNames)
        assertTrue(Files.size(history) > 0)
        assertTrue(probe.logs.isEmpty())
        assertTrue(backups().isEmpty())
        runtime.stop()
        assertFalse(checkNotNull(probe.session).invoke())
        probe.commands()
        assertEquals(listOf("sc" to listOf("sharecontrol")), probe.publications)

        Files.setLastModifiedTime(history, FileTime.fromMillis(0))
        val unchanged = Files.getLastModifiedTime(history)
        val next = StartupProbe()
        val second = injector(next, BaseMessages.domain)
        second.enable()
        probe.commands()
        assertEquals(listOf("sc" to listOf("sharecontrol")), probe.publications)
        assertEquals(listOf("sc" to listOf("sharecontrol")), next.publications)
        assertEquals(1, next.events.count { it == "started" })
        assertEquals(unchanged, Files.getLastModifiedTime(history))
        second.getInstance(PluginRuntime::class.java).stop()
    }

    @Test
    fun failedCommandPublicationInvalidatesTheSessionAndSkipsCompletion() {
        val probe = StartupProbe().apply { registration = { error("publication failed") } }
        val injector = injector(probe, BaseMessages.domain)

        val failure = assertThrows(IllegalStateException::class.java) { injector.enable() }
        injector.getInstance(PluginRuntime::class.java).stop()

        assertEquals("publication failed", failure.message)
        assertFalse(checkNotNull(probe.session)())
        assertFalse(Files.exists(directory.resolve("locale-history.properties")))
        assertEquals(
            listOf(
                "load",
                "assemble",
                "register",
                "attach",
                "expose",
                "attach stopped",
                "unregister",
                "load stopped",
            ),
            probe.events,
        )
    }

    private fun backups(): List<Path> = Files.newDirectoryStream(directory, "locale-history.*.bak").use { it.toList() }

    @Test
    fun resetWarnsOnceWithoutPrintingKeysAndKeepsTheInstalledTranslationActive() {
        val original = "private-key=one\nprivate-key=two".toByteArray()
        Files.write(directory.resolve("locale-history.properties"), original)
        val russian = Files.createDirectories(directory.resolve("locales")).resolve("ru.properties")
        val installed = "base.help=Custom help\n"
        Files.writeString(russian, installed)
        val probe = StartupProbe()
        val first = injector(probe, BaseMessages.domain)
        first.enable()

        val backup = backups().single()
        assertArrayEquals(original, Files.readAllBytes(backup))
        val warning = probe.logs.single()
        assertEquals(Level.WARNING, warning.level)
        assertTrue(warning.message.contains(backup.toString()))
        assertTrue(warning.message.contains("duplicate"))
        assertFalse(warning.message.contains("private-key"))
        val messages = first.getInstance(MessageService::class.java)
        assertEquals("Custom help", messages.resolve(BaseMessages.help(), null).plainText())
        assertEquals(installed, Files.readString(russian))
        first.getInstance(PluginRuntime::class.java).stop()

        val next = StartupProbe()
        val second = injector(next, BaseMessages.domain)
        second.enable()
        assertTrue(next.logs.isEmpty())
        assertEquals(listOf(backup), backups())
        second.getInstance(PluginRuntime::class.java).stop()
    }

    @Test
    fun historyIoFailureWarnsOnceAndKeepsThePublishedCommandActive() {
        Files.createDirectory(directory.resolve("locale-history.properties"))
        val probe = StartupProbe()
        val injector = injector(probe, BaseMessages.domain)

        injector.enable()

        val warning = probe.logs.single()
        assertEquals(Level.WARNING, warning.level)
        assertTrue(warning.thrown is IOException)
        assertTrue(checkNotNull(probe.session)())
        assertEquals(1, probe.events.count { it == "started" })
        injector.getInstance(PluginRuntime::class.java).stop()
    }

    @Test
    fun invalidCatalogsFailBeforeCommandBranchesAreResolved() {
        val probe = StartupProbe()
        val missingCatalog =
            MessageDomain(
                name = "startup-catalog-failure",
                resourceOwner = ShareControlStartupTest::class.java,
                expectedArguments = mapOf("entry" to emptySet()),
            )
        val injector = injector(probe, missingCatalog)
        val failure =
            assertThrows(IllegalStateException::class.java) {
                injector.enable()
            }

        assertTrue(failure.message.orEmpty().contains("messages/startup-catalog-failure/en.properties"))
        assertTrue(probe.events.none { it in listOf("assemble", "register", "attach", "expose", "started") })
    }

    @Test
    fun commandAssemblyFailurePreventsAttachmentAndPublication() {
        val probe = StartupProbe()
        val injector = injector(probe, BaseMessages.domain, failCommand = true)
        val failure =
            assertThrows(ProvisionException::class.java) {
                injector.enable()
            }

        assertTrue(failure.message.orEmpty().contains("command branch construction failed"))
        assertEquals(listOf("load", "assemble", "load stopped"), probe.events)
    }

    @Test
    fun failedRegistrationReleasesEarlierPermissionsAndPreventsAttachment() {
        val probe = StartupProbe(failRegistration = true)
        val injector = injector(probe, BaseMessages.domain)

        val failure = assertThrows(IllegalStateException::class.java) { injector.enable() }

        assertEquals("registration failed", failure.message)
        assertEquals(listOf("load", "assemble", "register", "unregister", "load stopped"), probe.events)
    }

    @Nested
    inner class CommandPublication {
        @Test
        fun firstDeferredPublicationCompletesStartupAndReloadOnlyRepublishes() {
            val probe = StartupProbe(deferred = true)
            val injector = injector(probe, BaseMessages.domain)
            injector.enable()
            val runtime = injector.getInstance(PluginRuntime::class.java)
            val history = directory.resolve("locale-history.properties")
            assertEquals(0, probe.resolutions)
            assertFalse(Files.exists(history))

            probe.registration = { assertEquals(0, probe.resolutions) }
            probe.commands()
            assertTrue(Files.size(history) > 0)
            probe.registration = {}
            probe.commands()
            assertEquals(listOf("expose", "started", "expose"), probe.events.takeLast(3))
            assertEquals(1, probe.resolutions)

            runtime.stop()
            probe.commands()
            assertEquals(2, probe.events.count { it == "expose" })
        }

        @Test
        fun deferredFailureRollsBackOnceAndKeepsTheOriginalFailure() {
            val history = Files.writeString(directory.resolve("locale-history.properties"), "version=2")
            val failure = IllegalStateException("registrar failed")
            val cleanup = IllegalStateException("detach failed")
            val probe = StartupProbe(deferred = true)
            probe.registration = { throw failure }
            probe.onDetach = { throw cleanup }
            val injector = injector(probe, BaseMessages.domain)
            injector.enable()

            val thrown = assertThrows(IllegalStateException::class.java) { probe.commands() }
            assertSame(failure, thrown)
            assertSame(cleanup, thrown.suppressed.single())
            assertFalse(checkNotNull(probe.session)())
            probe.commands()
            injector.getInstance(PluginRuntime::class.java).stop()
            assertEquals(0, probe.resolutions)
            assertEquals("version=2", Files.readString(history))
            assertTrue(backups().isEmpty())
            assertEquals(listOf("expose", "attach stopped", "unregister", "load stopped"), probe.events.takeLast(4))
        }

        @Test
        fun emptyRegistrationResultStopsTheRuntimeWithoutCompleting() {
            val probe = StartupProbe(deferred = true)
            probe.labels = emptySet()
            val injector = injector(probe, BaseMessages.domain)
            injector.enable()

            assertThrows(IllegalStateException::class.java) { probe.commands() }
            assertFalse(checkNotNull(probe.session)())
            assertEquals(0, probe.resolutions)
            assertEquals("load stopped", probe.events.last())
        }

        @Test
        fun stoppingBeforePublicationIgnoresThePendingEvent() {
            val probe = StartupProbe(deferred = true)
            val injector = injector(probe, BaseMessages.domain)
            injector.enable()
            injector.getInstance(PluginRuntime::class.java).stop()

            probe.commands()
            assertFalse("expose" in probe.events)
            assertEquals(0, probe.resolutions)
        }

        @Test
        fun stoppingInTheRegistrarPreventsCompletion() {
            val probe = StartupProbe(deferred = true)
            val injector = injector(probe, BaseMessages.domain)
            injector.enable()
            probe.registration = injector.getInstance(PluginRuntime::class.java)::stop

            probe.commands()
            assertFalse(checkNotNull(probe.session)())
            assertEquals(0, probe.resolutions)
        }

        @Test
        fun noBranchesCompleteAfterStartupWithoutWaitingForAnEvent() {
            val probe = StartupProbe(empty = true)
            val injector = injector(probe, BaseMessages.domain)
            injector.enable()
            assertEquals(listOf("attach", "started"), probe.events.takeLast(2))
            assertEquals(1, probe.resolutions)
            injector.getInstance(PluginRuntime::class.java).stop()
        }
    }

    private fun Injector.enable() {
        getInstance(PaperStartup::class.java).start(getInstance(PluginRuntime::class.java))
    }

    private fun injector(
        probe: StartupProbe,
        domain: MessageDomain,
        failCommand: Boolean = false,
    ): Injector {
        Files.writeString(
            directory.resolve("config.yml"),
            """
            config-version: 1
            locale:
              console: ru-RU
            defaults: {}
            worlds: {}
            """.trimIndent(),
        )
        val paperModule = PaperModule { error("Paper server is unavailable") }
        val production = Modules.override(ConfigurationModule(), paperModule, AccessModule())
        return Guice.createInjector(
            RuntimeModule(),
            CommandsModule(),
            MessagesModule(),
            production.with(ConfigurationFixture(directory, probe), CommandFixture(probe, domain, failCommand)),
        )
    }

    private class ConfigurationFixture(
        private val directory: Path,
        private val probe: StartupProbe,
    ) : AbstractModule() {
        @Provides
        @Singleton
        fun provideConfiguration(catalogs: MessageCatalogStore): PaperConfiguration =
            PaperConfiguration(directory, Logger.getAnonymousLogger(), catalogs)

        @Provides
        fun provideConfigurationLifecycle(configuration: PaperConfiguration): ConfigurationLifecycle =
            ConfigurationLifecycle(saveDefaultConfig = {}, configuration = configuration)

        @Provides
        fun completion(catalogs: MessageCatalogStore): StartupCompletion {
            probe.resolutions++
            val logger = Logger.getAnonymousLogger()
            logger.useParentHandlers = false
            logger.addHandler(probe)
            val maintenance = LocaleMaintenance(directory, catalogs.reference(), logger)
            val completion = LocaleStartupCompletion(maintenance, logger)
            return StartupCompletion {
                probe.events += "started"
                completion.onStarted()
            }
        }
    }

    private class CommandFixture(
        private val probe: StartupProbe,
        private val domain: MessageDomain,
        private val failCommand: Boolean,
    ) : AbstractModule() {
        override fun configure() {
            bind(StartupProbe::class.java).toInstance(probe)
            Multibinder.newSetBinder(binder(), MessageDomain::class.java).addBinding().toInstance(domain)
            val actions = Multibinder.newSetBinder(binder(), ActionPermission::class.java)
            actions.addBinding().toInstance(BlockPermissions.PLACE)
            if (probe.failRegistration) {
                actions.addBinding().toInstance(BlockPermissions.BYPASS_PROTECTION)
            }

            binder().bindLifecycle(StartupStage.ATTACH, AttachmentProbe::class.java)
            binder().bindLifecycle(StartupStage.LOAD, LoadProbe::class.java)
        }

        @Provides
        fun registrar(): PermissionRegistrar = probe

        @Provides
        fun publication(
            rootCommand: PaperCommands,
            startup: PaperStartup,
        ): PaperCommandRegistrationLifecycle {
            val dispatcher = if (probe.empty) PaperCommands(RootCommand(emptyMap()), emptyMap()) else rootCommand
            return PaperCommandRegistrationLifecycle(dispatcher, startup) { publication ->
                probe.session = publication::isCurrent
                probe.commands = {
                    publication.publish { name, aliases ->
                        probe.publications += name to aliases
                        probe.events += "expose"
                        probe.exposedCommand = dispatcher
                        probe.registration()
                        probe.labels
                    }
                }

                if (!probe.deferred) {
                    probe.commands()
                    assertEquals(0, probe.resolutions)
                }
            }
        }

        @ProvidesIntoMap
        @StringMapKey("instrumented")
        fun commandBranch(
            messages: MessageService,
            settings: PluginSettings,
        ): CommandBranch {
            probe.events += "assemble"
            assertEquals(Locale.forLanguageTag("ru-RU"), settings.current.locales.console)
            messages.resolve(BaseMessages.help(), Locale.CANADA_FRENCH)
            check(!failCommand) { "command branch construction failed" }
            return CommandBranch { _, _ -> true }
        }
    }

    private class StartupProbe(
        val deferred: Boolean = false,
        val empty: Boolean = false,
        val failRegistration: Boolean = false,
    ) : Handler(),
        PermissionRegistrar {
        val events = mutableListOf<String>()
        val logs = mutableListOf<LogRecord>()
        val publications = mutableListOf<Pair<String, List<String>>>()
        var exposedCommand: PaperCommands? = null
        var session: (() -> Boolean)? = null
        var resolutions = 0
        var labels = setOf("sc", "sharecontrol")
        var registration: () -> Unit = {}
        var onDetach: () -> Unit = {}
        lateinit var commands: () -> Unit

        override fun register(action: ActionPermission): AutoCloseable {
            check(!failRegistration || "register" !in events) { "registration failed" }
            events += "register"
            return AutoCloseable { events += "unregister" }
        }

        override fun publish(record: LogRecord) {
            logs += record
        }

        override fun flush() = Unit

        override fun close() = Unit
    }

    private class LoadProbe
        @Inject
        constructor(
            private val probe: StartupProbe,
        ) : LifecycleComponent {
            override fun start() {
                probe.events += "load"
            }

            override fun stop() {
                probe.events += "load stopped"
            }
        }

    private class AttachmentProbe
        @Inject
        constructor(
            private val probe: StartupProbe,
        ) : LifecycleComponent {
            override fun start() {
                probe.events += "attach"
            }

            override fun stop() {
                probe.events += "attach stopped"
                probe.onDetach()
            }
        }
}
