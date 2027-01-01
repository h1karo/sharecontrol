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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import ru.h1karo.sharecontrol.command.CommandBranch
import ru.h1karo.sharecontrol.command.CommandsModule
import ru.h1karo.sharecontrol.messages.LocaleSettings
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore
import ru.h1karo.sharecontrol.messages.guice.MessagesModule
import ru.h1karo.sharecontrol.runtime.PluginRuntime
import ru.h1karo.sharecontrol.runtime.RuntimeModule
import ru.h1karo.sharecontrol.updates.RecordingCommandContext
import ru.h1karo.sharecontrol.updates.UpdateCheckService
import ru.h1karo.sharecontrol.updates.UpdateEnvironment
import ru.h1karo.sharecontrol.updates.UpdatePlatform
import ru.h1karo.sharecontrol.updates.UpdateSettings
import ru.h1karo.sharecontrol.updates.command.UpdateCheckCommand
import ru.h1karo.sharecontrol.updates.github.GitHubReleaseClient
import ru.h1karo.sharecontrol.updates.github.GitHubTransport
import ru.h1karo.sharecontrol.updates.release.Artifact
import ru.h1karo.sharecontrol.updates.release.PlatformVersion
import ru.h1karo.sharecontrol.updates.release.SelectionInput
import ru.h1karo.sharecontrol.updates.release.SelectionResult
import ru.h1karo.sharecontrol.updates.release.SelectionResult.Unavailable
import java.io.IOException
import java.net.http.HttpResponse
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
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
        val context = RecordingCommandContext(messages, locale = Locale.forLanguageTag("ru"), permitted = false)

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
                SelectionResult.Current(installedVersion = "4.0.0", compatibleVersion = "3.9.9")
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
        val context = RecordingCommandContext(injector.getInstance(MessageService::class.java))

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
    fun scheduledRefreshSharesManualRequestAndOnlyPermittedJoinsReadCompletedUpdates() {
        val platform = TestUpdatePlatform()
        val calls = AtomicInteger()
        val inputs = AtomicInteger()
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val service =
            UpdateCheckService(Logger.getAnonymousLogger()) {
                if (calls.incrementAndGet() == 2) {
                    started.countDown()
                    assertTrue(finish.await(5, TimeUnit.SECONDS))
                    UPDATE
                } else {
                    SelectionResult.NoCompatibleBuild
                }
            }
        val environment =
            UpdateEnvironment {
                inputs.incrementAndGet()
                INPUT
            }
        val handler = RecordingHandler()
        val injector = createInjector(environment, service, testLogger(handler), platform = platform)
        val runtime = injector.getInstance(PluginRuntime::class.java)
        val command = injector.getInstance(COMMAND_BRANCHES_KEY).getValue("update")
        val messages = injector.getInstance(MessageService::class.java)
        try {
            runtime.start()
            assertTrue(handler.logged.await(5, TimeUnit.SECONDS))
            val join = checkNotNull(platform.join)
            platform.timers.single().invoke()
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertNull(join { true })

            val context = RecordingCommandContext(messages)
            command.execute(context, listOf("check"))
            finish.countDown()
            assertTrue(context.replyLatch.await(5, TimeUnit.SECONDS))
            assertEquals(2, calls.get())
            val before = inputs.get()
            assertNull(
                join { node ->
                    assertEquals("sharecontrol.notify.update", node)
                    false
                },
            )
            assertEquals(before, inputs.get())

            val notice = checkNotNull(join { true })
            assertEquals(Message.Cause.STANDALONE_NOTICE, notice.cause)
            val rendered = messages.resolve(notice, Locale.ENGLISH).plainText()
            assertEquals("[ShareControl] " + context.replies.single(), rendered)
            assertEquals(2, calls.get())
        } finally {
            finish.countDown()
            runtime.stop()
        }

        assertNull(platform.join)
        assertNull(platform.configure)
        assertTrue(platform.timers.isEmpty())
    }

    @Test
    fun replacingTheScheduleKeepsManualChecksAvailableAndRemovesRegistrationsOnStop() {
        val platform = TestUpdatePlatform()
        val calls = AtomicInteger()
        val service =
            UpdateCheckService(Logger.getAnonymousLogger()) {
                calls.incrementAndGet()
                SelectionResult.NoCompatibleBuild
            }
        val handler = RecordingHandler()
        val injector = createInjector(UpdateEnvironment { INPUT }, service, testLogger(handler), platform = platform)
        val runtime = injector.getInstance(PluginRuntime::class.java)
        val command = injector.getInstance(COMMAND_BRANCHES_KEY).getValue("update")
        val messages = injector.getInstance(MessageService::class.java)
        try {
            runtime.start()
            assertTrue(handler.logged.await(5, TimeUnit.SECONDS))
            val join = checkNotNull(platform.join)
            val configure = checkNotNull(platform.configure)
            configure(UpdateSettings(notifyOnJoin = false))
            assertNull(join { error("Disabled notices should skip permission lookup") })
            assertEquals(1, platform.timers.size)
            configure(UpdateSettings(backgroundChecks = false))
            assertTrue(platform.timers.isEmpty())
            assertNull(service.findCachedResult(INPUT))

            val manual = RecordingCommandContext(messages)
            command.execute(manual, listOf("check"))
            assertTrue(manual.replyLatch.await(5, TimeUnit.SECONDS))
            assertEquals(2, calls.get())
            assertNull(join { true })
            configure(UpdateSettings())
            configure(UpdateSettings())
            assertEquals(1, platform.timers.size)
        } finally {
            runtime.stop()
        }

        assertNull(platform.join)
        assertNull(platform.configure)
        assertTrue(platform.timers.isEmpty())
    }

    @Test
    fun rejectedTimerPreparationPreservesThePreviousNoticeAndCache() {
        val platform = TestUpdatePlatform()
        val service = UpdateCheckService(Logger.getAnonymousLogger()) { UPDATE }
        val handler = RecordingHandler()
        val injector = createInjector(UpdateEnvironment { INPUT }, service, testLogger(handler), platform = platform)
        val runtime = injector.getInstance(PluginRuntime::class.java)
        try {
            runtime.start()
            assertTrue(handler.logged.await(5, TimeUnit.SECONDS))
            val original = platform.timers.single()
            val apply = checkNotNull(platform.configure)
            platform.onRegister = { error("registration rejected") }
            assertThrows(IllegalStateException::class.java) {
                apply(UpdateSettings(intervalMinutes = 5, notifyOnJoin = false))
            }

            assertSame(original, platform.timers.single())
            assertSame(UPDATE, service.findCachedResult(INPUT))
            val join = checkNotNull(platform.join)
            assertEquals(Message.Cause.STANDALONE_NOTICE, join { true }?.cause)
        } finally {
            runtime.stop()
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun manualResultUsesPublishedJoinSettingAfterFailedRetirement(notify: Boolean) {
        val platform = TestUpdatePlatform()
        val handler = RecordingHandler()
        val service = UpdateCheckService(Logger.getAnonymousLogger()) { UPDATE }
        val injector = createInjector(UpdateEnvironment { INPUT }, service, testLogger(handler), platform = platform)
        val runtime = injector.getInstance(PluginRuntime::class.java)
        val messages = injector.getInstance(MessageService::class.java)
        val command = injector.getInstance(COMMAND_BRANCHES_KEY).getValue("update")
        val join: ((String) -> Boolean) -> Message?
        try {
            runtime.start()
            assertTrue(handler.logged.await(5, TimeUnit.SECONDS))
            join = checkNotNull(platform.join)
            val apply = checkNotNull(platform.configure)
            apply(UpdateSettings(notifyOnJoin = !notify))
            assertSame(UPDATE, service.findCachedResult(INPUT))
            val failure = IllegalStateException("old timer")
            platform.onTimerClose = failOnClose(failure)
            val candidate = UpdateSettings(intervalMinutes = 5, notifyOnJoin = notify)
            assertSame(failure, assertThrows(IllegalStateException::class.java) { apply(candidate) })
            assertNull(service.findCachedResult(INPUT))

            val manual = RecordingCommandContext(messages)
            command.execute(manual, listOf("check"))
            assertTrue(manual.replyLatch.await(5, TimeUnit.SECONDS))
            assertSame(UPDATE, service.findCachedResult(INPUT))
            assertNull(join { false })
            val notice = join { it == "sharecontrol.notify.update" }
            val expected = if (notify) "[ShareControl] " + manual.replies.single() else null
            assertEquals(expected, notice?.let { messages.resolve(it, Locale.ENGLISH).plainText() })
        } finally {
            runtime.stop()
        }

        assertNull(join { error("Stopped notices should skip permission lookup") })
    }

    @Test
    fun failedRetirementDisarmsBothTimersAndRetryAdoptsOnlyItsOwnTimer() {
        val platform = TestUpdatePlatform()
        val callbacks = mutableListOf<() -> Unit>()
        platform.onRegister = { tick ->
            callbacks += tick
            tick()
        }
        var reads = 0
        val environment =
            UpdateEnvironment {
                reads++
                null
            }
        val runtime = createInjector(environment, platform = platform).getInstance(PluginRuntime::class.java)
        val retirement = IllegalStateException("old timer")
        val abandonment = IllegalStateException("new timer")
        val failures = ArrayDeque(listOf(retirement, abandonment))
        platform.onTimerClose = {
            callbacks.forEach { it() }
            failures.removeFirstOrNull()?.let { throw it }
        }

        val original: () -> Unit
        val abandoned: () -> Unit
        val adopted: () -> Unit
        try {
            runtime.start()
            original = platform.timers.single()
            val apply = checkNotNull(platform.configure)
            val candidate = UpdateSettings(intervalMinutes = 5)
            val thrown = assertThrows(IllegalStateException::class.java) { apply(candidate) }
            assertSame(retirement, thrown)
            assertEquals(listOf(abandonment), thrown.suppressed.toList())
            assertTrue(platform.timers.isEmpty())
            assertEquals(1, reads)

            abandoned = callbacks.single { it !== original }
            original()
            assertEquals(1, reads)
            abandoned()
            assertEquals(1, reads)

            apply(candidate)
            adopted = platform.timers.single()
            assertEquals(2, reads)
            original()
            assertEquals(2, reads)
            abandoned()
            assertEquals(2, reads)
            adopted()
            assertEquals(3, reads)
        } finally {
            runtime.stop()
        }

        assertTrue(platform.timers.isEmpty())
        original()
        assertEquals(3, reads)
        abandoned()
        assertEquals(3, reads)
        adopted()
        assertEquals(3, reads)
    }

    @Test
    fun failedImmediateCheckLeavesTheNewTimerOwnedUntilStop() {
        val platform = TestUpdatePlatform()
        var reads = 0
        val failure = IllegalStateException("environment")
        val environment =
            UpdateEnvironment {
                reads++
                if (reads == 2) {
                    throw failure
                }

                null
            }
        val runtime = createInjector(environment, platform = platform).getInstance(PluginRuntime::class.java)
        try {
            runtime.start()
            val apply = checkNotNull(platform.configure)
            val old = platform.timers.single()
            val candidate = UpdateSettings(intervalMinutes = 5)
            assertSame(failure, assertThrows(IllegalStateException::class.java) { apply(candidate) })
            old()
            assertEquals(2, reads)
            platform.timers.single().invoke()
            assertEquals(3, reads)
            apply(candidate.copy(notifyOnJoin = false))
            assertEquals(3, reads)
        } finally {
            runtime.stop()
        }

        assertTrue(platform.timers.isEmpty())
    }

    @Test
    fun adoptedTimerCanRetryTheSameInputAfterRejectedSubmission() {
        val queue = LinkedBlockingQueue<Runnable>()
        val platform = TestUpdatePlatform { queue.add(it) }
        val worker = Executors.newSingleThreadExecutor()
        val refusal = RejectedExecutionException("temporary refusal")
        val executor =
            object : ExecutorService by worker {
                private var reject = true

                override fun execute(command: Runnable) {
                    if (reject) {
                        reject = false
                        throw refusal
                    }

                    worker.execute(command)
                }
            }
        val logger = Logger.getAnonymousLogger()
        val service = UpdateCheckService(logger, executor, platform::enqueueDelivery) { CURRENT }
        var input: SelectionInput? = null
        val injector = createInjector(UpdateEnvironment { input }, service, logger, platform = platform)
        val runtime = injector.getInstance(PluginRuntime::class.java)
        try {
            runtime.start()
            input = INPUT
            // A join miss must leave the executor's one-shot rejection for the first scheduled check.
            assertNull(checkNotNull(platform.join).invoke { true })
            val apply = checkNotNull(platform.configure)
            val thrown =
                assertThrows(RejectedExecutionException::class.java) {
                    apply(UpdateSettings(intervalMinutes = 5))
                }

            assertSame(refusal, thrown)
            assertNull(service.findCachedResult(INPUT))
            platform.timers.single().invoke()
            checkNotNull(queue.poll(5, TimeUnit.SECONDS)).run()
            assertEquals(CURRENT, service.findCachedResult(INPUT))
        } finally {
            runtime.stop()
        }
    }

    @Test
    fun stopInvalidatesQueuedRepliesBeforeDetachingRegistrations() {
        val queue = LinkedBlockingQueue<Runnable>()
        val platform = TestUpdatePlatform { queue.add(it) }
        val service =
            UpdateCheckService(Logger.getAnonymousLogger(), delivery = platform::enqueueDelivery) {
                SelectionResult.NoCompatibleBuild
            }
        val injector = createInjector(UpdateEnvironment { null }, service, platform = platform)
        val runtime = injector.getInstance(PluginRuntime::class.java)
        var replies = 0

        try {
            runtime.start()
            service.checkAndDeliver(INPUT) { replies++ }
            val queued = checkNotNull(queue.poll(5, TimeUnit.SECONDS))
            platform.onSubscriptionClose = { queued.run() }
        } finally {
            runtime.stop()
        }

        assertEquals(0, replies)
    }

    @Test
    fun stopClosesPendingAndActiveTimersAndWorkersDespiteIndependentFailures() {
        val platform = TestUpdatePlatform()
        val executor = Executors.newSingleThreadExecutor()
        val service = UpdateCheckService(Logger.getAnonymousLogger(), executor) { SelectionResult.NoCompatibleBuild }
        val injector = createInjector(UpdateEnvironment { null }, service, platform = platform)
        val runtime = injector.getInstance(PluginRuntime::class.java)
        val observer = IllegalStateException("subscription")
        val timer = IllegalStateException("timer")
        val listener = IllegalStateException("join")
        platform.onSubscriptionClose = failOnClose(observer)
        platform.onTimerClose = failOnClose(timer)
        platform.onJoinClose = failOnClose(listener)
        runtime.start()
        val pending = checkNotNull(platform.prepareChange)(UpdateSettings(intervalMinutes = 5))
        assertEquals(2, platform.timers.size)

        val thrown = assertThrows(IllegalStateException::class.java) { runtime.stop() }
        assertSame(observer, thrown)
        assertEquals(listOf(timer, listener), thrown.suppressed.toList())
        assertTrue(executor.isTerminated)
        assertNull(platform.join)
        assertNull(platform.configure)
        assertTrue(platform.timers.isEmpty())
        assertThrows(IllegalStateException::class.java) { pending.activate() }
        pending.close()
    }

    @Test
    fun attachmentFailureClosesTheUpdateService() {
        val executor = Executors.newSingleThreadExecutor()
        val service = UpdateCheckService(Logger.getAnonymousLogger(), executor) { CURRENT }
        val error = IllegalStateException("environment unavailable")
        val platform = TestUpdatePlatform()
        val listenerFailure = IllegalStateException("join")
        platform.onTimerClose = failOnClose(error)
        platform.onJoinClose = failOnClose(listenerFailure)
        val injector = createInjector(UpdateEnvironment { throw error }, service, platform = platform)
        val runtime = injector.getInstance(PluginRuntime::class.java)

        try {
            assertSame(error, assertThrows(IllegalStateException::class.java) { runtime.start() })
            assertEquals(listOf(listenerFailure), error.suppressed.toList())
            assertNull(platform.join)
            assertTrue(platform.timers.isEmpty())
            assertTrue(executor.isShutdown)
            runtime.stop()
        } finally {
            service.close()
        }
    }

    @Test
    fun replacingRefreshDiscardsQueuedBackgroundLogsAndSourceWarnings() {
        val queue = LinkedBlockingQueue<Runnable>()
        val platform = TestUpdatePlatform { queue.add(it) }
        val handler = RecordingHandler()
        val logger = testLogger(handler)
        var selection: SelectionResult = CURRENT
        val service = UpdateCheckService(logger, delivery = platform::enqueueDelivery) { selection }
        val runtime =
            createInjector(UpdateEnvironment { INPUT }, service, logger, platform = platform)
                .getInstance(PluginRuntime::class.java)

        try {
            runtime.start()
            val current = checkNotNull(queue.poll(5, TimeUnit.SECONDS))
            selection = Unavailable(Unavailable.Category.TRANSPORT, IOException("offline"))
            val configure = checkNotNull(platform.configure)
            configure(UpdateSettings(intervalMinutes = 1))
            val warning = checkNotNull(queue.poll(5, TimeUnit.SECONDS))
            val completion = checkNotNull(queue.poll(5, TimeUnit.SECONDS))
            configure(UpdateSettings(backgroundChecks = false))
            listOf(current, warning, completion).forEach(Runnable::run)
            assertTrue(handler.records.isEmpty())

            configure(UpdateSettings())
            checkNotNull(queue.poll(5, TimeUnit.SECONDS)).run()
            checkNotNull(queue.poll(5, TimeUnit.SECONDS)).run()
            assertEquals(listOf("ShareControl update check failed: TRANSPORT"), handler.records.map { it.message })
        } finally {
            runtime.stop()
            logger.removeHandler(handler)
        }
    }

    @Test
    fun sharedFailureLogsOneTransportCauseAndDeliversOnlyTheSafeOutcome() {
        val handler = RecordingHandler()
        val logger = testLogger(handler)
        val platform = TestUpdatePlatform()
        val entered = CountDownLatch(1)
        val requests = AtomicInteger()
        val response = CompletableFuture<HttpResponse<ByteArray>>()
        val transport =
            GitHubTransport { _, _ ->
                requests.incrementAndGet()
                entered.countDown()
                response
            }
        val client = GitHubReleaseClient(transport::requestText)
        val service = UpdateCheckService(logger, lookup = client::check)
        val injector = createInjector(UpdateEnvironment { INPUT }, service, logger, platform = platform)
        val runtime = injector.getInstance(PluginRuntime::class.java)
        val command = injector.getInstance(COMMAND_BRANCHES_KEY).getValue("update")
        val context = RecordingCommandContext(injector.getInstance(MessageService::class.java))
        val failure = IOException("offline")
        try {
            runtime.start()
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            platform.timers.single().invoke()
            command.execute(context, listOf("check"))
            response.completeExceptionally(failure)
            assertTrue(context.replyLatch.await(5, TimeUnit.SECONDS))
            assertEquals(listOf("Could not check for ShareControl updates. Try again later."), context.replies)
            assertSame(SelectionResult.SourceUnavailable, service.findCachedResult(INPUT))
        } finally {
            response.cancel(true)
            runtime.stop()
        }

        assertEquals(1, requests.get())
        val warning = handler.records.single()
        assertEquals(Level.WARNING, warning.level)
        assertEquals("ShareControl update check failed: TRANSPORT", warning.message)
        assertSame(failure, warning.thrown.cause)
    }

    @Test
    fun manualCheckLogsTheUpdateSourceFailure() {
        val logHandler = RecordingHandler()
        val logger = testLogger(logHandler)
        val failure = IllegalStateException("metadata offline")
        val service = UpdateCheckService(logger) { throw failure }
        val injector =
            createInjector(
                service = service,
                environment = UpdateEnvironment { INPUT },
                logger = logger,
            )
        val command = injector.getInstance(COMMAND_BRANCHES_KEY).getValue("update")

        try {
            val context = RecordingCommandContext(injector.getInstance(MessageService::class.java))
            command.execute(context, listOf("check"))
            assertTrue(context.replyLatch.await(5, TimeUnit.SECONDS))

            assertTrue(logHandler.logged.await(5, TimeUnit.SECONDS))
            assertEquals(
                listOf("ShareControl update check failed: UNEXPECTED"),
                logHandler.records.map { it.message },
            )
            assertEquals(Level.WARNING, logHandler.records.single().level)
            assertSame(failure, logHandler.records.single().thrown)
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

    private fun failOnClose(failure: Throwable): () -> Unit = { throw failure }

    private fun createInjector(
        environment: UpdateEnvironment,
        service: UpdateCheckService? = null,
        logger: Logger = Logger.getAnonymousLogger(),
        consoleLocale: Locale = Locale.ENGLISH,
        platform: TestUpdatePlatform = TestUpdatePlatform(),
    ) = Guice
        .createInjector(
            Modules
                .override(CommandsModule(), RuntimeModule(), UpdatesModule(), MessagesModule())
                .with(TestBindings(environment, service, logger, consoleLocale, platform)),
        )

    private class TestBindings(
        private val environment: UpdateEnvironment,
        private val service: UpdateCheckService?,
        private val logger: Logger,
        private val consoleLocale: Locale,
        private val platform: TestUpdatePlatform,
    ) : AbstractModule() {
        @Provides
        @Singleton
        fun snapshots(store: MessageCatalogStore): MessageSnapshotProvider {
            val snapshot = store.loadPackaged(LocaleSettings(console = consoleLocale))
            return MessageSnapshotProvider { snapshot }
        }

        override fun configure() {
            bind(UpdatePlatform::class.java).toInstance(platform)
            bind(UpdateEnvironment::class.java).toInstance(environment)
            service?.let { providedService ->
                bind(UpdateCheckService::class.java).toInstance(providedService)
            }
            bind(Logger::class.java)
                .annotatedWith(Names.named("sharecontrol.updates"))
                .toInstance(logger)
        }
    }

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

    private companion object {
        val INPUT =
            SelectionInput(
                platform = PlatformVersion(type = "paper", version = "265"),
                minecraftVersion = "26.3",
                javaFeature = 25,
                channel = "stable",
                installedVersion = "4.0.0",
            )
        val CURRENT = SelectionResult.Current(installedVersion = "4.0.0", compatibleVersion = "4.0.0")
        val UPDATE =
            SelectionResult.Update("5.0.0", Artifact("ShareControl-Paper.jar", "a".repeat(64), 25, emptyList()))
        val COMMAND_BRANCHES_KEY: Key<Map<String, CommandBranch>> =
            Key.get(object : TypeLiteral<Map<String, CommandBranch>>() {})
    }
}
