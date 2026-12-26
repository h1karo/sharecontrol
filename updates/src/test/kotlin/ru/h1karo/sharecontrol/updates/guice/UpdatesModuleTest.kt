// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.guice

import com.google.inject.AbstractModule
import com.google.inject.Guice
import com.google.inject.Key
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.TypeLiteral
import com.google.inject.name.Names
import com.google.inject.util.Modules
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.command.CommandBranch
import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.command.CommandsModule
import ru.h1karo.sharecontrol.messages.LocaleSettings
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageCatalogStore
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.MessagesModule
import ru.h1karo.sharecontrol.runtime.PluginRuntime
import ru.h1karo.sharecontrol.runtime.RuntimeModule
import ru.h1karo.sharecontrol.updates.GitHubReleaseClient
import ru.h1karo.sharecontrol.updates.PlatformVersion
import ru.h1karo.sharecontrol.updates.SelectionInput
import ru.h1karo.sharecontrol.updates.SelectionResult
import ru.h1karo.sharecontrol.updates.UpdateCheckService
import ru.h1karo.sharecontrol.updates.UpdateEnvironment
import ru.h1karo.sharecontrol.updates.command.UpdateCheckCommand
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

internal class UpdatesModuleTest {
    @Test
    fun contributesUpdateBranchAndSharedServiceToInjector() {
        val service = UpdateCheckService(Logger.getAnonymousLogger()) { SelectionResult.NoCompatibleBuild }
        val injector = createInjector(service = service, environment = UpdateEnvironment { INPUT })

        try {
            val branches = injector.getInstance(COMMAND_BRANCHES_KEY)

            assertEquals(setOf("update"), branches.keys)
            assertTrue(branches.getValue("update") is UpdateCheckCommand)
            assertSame(service, injector.getInstance(UpdateCheckService::class.java))
        } finally {
            service.close()
        }
    }

    @Test
    fun populatedBranchDeniesBeforeReadingEnvironmentOrCallingTheService() {
        val environmentCalls = AtomicInteger()
        val lookupCalls = AtomicInteger()
        val service =
            UpdateCheckService(Logger.getAnonymousLogger()) {
                lookupCalls.incrementAndGet()
                SelectionResult.NoCompatibleBuild
            }
        val environment =
            UpdateEnvironment {
                environmentCalls.incrementAndGet()
                INPUT
            }
        val injector = createInjector(service = service, environment = environment)
        val command = injector.getInstance(COMMAND_BRANCHES_KEY).getValue("update")
        val messages = injector.getInstance(MessageService::class.java)
        val context = TestCommandContext(messages, locale = Locale.forLanguageTag("ru"), permitted = false)

        try {
            assertTrue(command.execute(context, listOf("check")))
            assertEquals(
                "[ShareControl] Недостаточно прав. Требуется " +
                    "${UpdateCheckCommand.PERMISSION}.",
                context.replies.single(),
            )
            assertEquals(listOf(UpdateCheckCommand.PERMISSION), context.checkedPermissions)
            assertEquals(0, environmentCalls.get())
            assertEquals(0, lookupCalls.get())
        } finally {
            service.close()
        }
    }

    @Test
    fun startupAndAuthorizedManualCheckShareOneInFlightServiceRequest() {
        val lookupStarted = CountDownLatch(1)
        val finishLookup = CountDownLatch(1)
        val lookupCalls = AtomicInteger()
        val service =
            UpdateCheckService(Logger.getAnonymousLogger()) {
                lookupCalls.incrementAndGet()
                lookupStarted.countDown()
                check(finishLookup.await(5, TimeUnit.SECONDS)) {
                    "Timed out waiting for the test to release the lookup"
                }
                SelectionResult.Current("3.9.9")
            }
        val environmentCalls = AtomicInteger()
        val environment =
            UpdateEnvironment {
                environmentCalls.incrementAndGet()
                INPUT
            }
        val logHandler = RecordingHandler()
        val logger = testLogger(logHandler)
        val injector =
            createInjector(
                service = service,
                environment = environment,
                logger = logger,
                consoleLocale = Locale.forLanguageTag("ru"),
            )
        val runtime = injector.getInstance(PluginRuntime::class.java)
        val command = injector.getInstance(COMMAND_BRANCHES_KEY).getValue("update")
        val context = TestCommandContext(injector.getInstance(MessageService::class.java))

        try {
            runtime.start()
            assertTrue(lookupStarted.await(5, TimeUnit.SECONDS))
            assertTrue(command.execute(context, listOf("check")))
            assertEquals(1, lookupCalls.get())
            assertEquals(2, environmentCalls.get())

            finishLookup.countDown()
            assertTrue(context.replyLatch.await(5, TimeUnit.SECONDS))
            assertEquals(
                "Installed ShareControl 4.0.0 is current for this server.",
                context.replies.single(),
            )
            assertTrue(logHandler.logged.await(5, TimeUnit.SECONDS))
            assertEquals(
                listOf("Установленная версия ShareControl 4.0.0 актуальна для этого сервера."),
                logHandler.records.map { it.message },
            )
        } finally {
            finishLookup.countDown()
            runtime.stop()
            logger.removeHandler(logHandler)
            logHandler.close()
        }
    }

    @Test
    fun attachmentFailureClosesTheUpdateService() {
        val executor = Executors.newSingleThreadExecutor()
        val service = UpdateCheckService(Logger.getAnonymousLogger(), executor) { SelectionResult.Current("4.0.0") }
        val error = IllegalStateException("environment unavailable")
        val injector = createInjector(UpdateEnvironment { throw error }, service)
        val runtime = injector.getInstance(PluginRuntime::class.java)

        try {
            assertSame(error, assertThrows(IllegalStateException::class.java) { runtime.start() })
            assertTrue(executor.isShutdown)
            runtime.stop()
        } finally {
            service.close()
        }
    }

    @Test
    fun manualCheckLogsTheUpdateSourceFailure() {
        val logHandler = RecordingHandler()
        val logger = testLogger(logHandler)
        val service = UpdateCheckService(logger) { SelectionResult.Unavailable("metadata offline") }
        val injector =
            createInjector(
                service = service,
                environment = UpdateEnvironment { INPUT },
                logger = logger,
            )
        val command = injector.getInstance(COMMAND_BRANCHES_KEY).getValue("update")

        try {
            val context = TestCommandContext(injector.getInstance(MessageService::class.java))
            command.execute(context, listOf("check"))
            assertTrue(context.replyLatch.await(5, TimeUnit.SECONDS))

            assertTrue(logHandler.logged.await(5, TimeUnit.SECONDS))
            assertEquals(
                listOf("ShareControl update check failed: metadata offline"),
                logHandler.records.map { it.message },
            )
            assertEquals(Level.WARNING, logHandler.records.single().level)
        } finally {
            service.close()
            logger.removeHandler(logHandler)
            logHandler.close()
        }
    }

    @Test
    fun providesOneReleaseClientInstanceForTheInjector() {
        val injector = createInjector(environment = UpdateEnvironment { INPUT })
        val firstService = injector.getInstance(UpdateCheckService::class.java)

        try {
            val first = injector.getInstance(GitHubReleaseClient::class.java)
            val second = injector.getInstance(GitHubReleaseClient::class.java)
            val secondService = injector.getInstance(UpdateCheckService::class.java)

            assertSame(first, second)
            assertSame(firstService, secondService)
        } finally {
            firstService.close()
        }
    }

    private fun createInjector(
        environment: UpdateEnvironment,
        service: UpdateCheckService? = null,
        logger: Logger = Logger.getAnonymousLogger(),
        consoleLocale: Locale = Locale.ENGLISH,
    ) = Guice
        .createInjector(
            Modules
                .override(CommandsModule(), RuntimeModule(), UpdatesModule(), MessagesModule())
                .with(
                    object : AbstractModule() {
                        @Provides
                        @Singleton
                        fun snapshots(store: MessageCatalogStore): MessageSnapshotProvider {
                            val snapshot = store.loadPackaged(LocaleSettings(console = consoleLocale))
                            return MessageSnapshotProvider { snapshot }
                        }

                        override fun configure() {
                            bind(UpdateEnvironment::class.java).toInstance(environment)
                            service?.let { providedService ->
                                bind(UpdateCheckService::class.java).toInstance(providedService)
                            }
                            bind(Logger::class.java)
                                .annotatedWith(Names.named("sharecontrol.updates"))
                                .toInstance(logger)
                        }
                    },
                ),
        )

    private fun testLogger(handler: Handler): Logger =
        Logger.getAnonymousLogger().apply {
            useParentHandlers = false
            level = Level.ALL
            addHandler(handler)
        }

    private class RecordingHandler : Handler() {
        val records = CopyOnWriteArrayList<LogRecord>()
        val logged = CountDownLatch(1)

        init {
            level = Level.ALL
        }

        override fun publish(record: LogRecord) {
            records += record
            logged.countDown()
        }

        override fun flush() = Unit

        override fun close() = Unit
    }

    private class TestCommandContext(
        private val messages: MessageService,
        private val locale: Locale = Locale.ENGLISH,
        private val permitted: Boolean = true,
    ) : CommandContext {
        val replies = mutableListOf<String>()
        val replyLatch = CountDownLatch(1)
        val checkedPermissions = mutableListOf<String>()

        override fun hasPermission(permission: String): Boolean {
            checkedPermissions += permission
            return permitted
        }

        override fun reply(message: Message) {
            replies += messages.resolve(message, locale).plainText()
            replyLatch.countDown()
        }
    }

    private companion object {
        val INPUT =
            SelectionInput(
                platform = PlatformVersion(type = "paper", version = "265"),
                minecraftVersion = "26.3",
                javaFeature = 25,
                channel = "stable",
                installedVersion = "4.0.0",
            )
        val COMMAND_BRANCHES_KEY: Key<Map<String, CommandBranch>> =
            Key.get(object : TypeLiteral<Map<String, CommandBranch>>() {})
    }
}
