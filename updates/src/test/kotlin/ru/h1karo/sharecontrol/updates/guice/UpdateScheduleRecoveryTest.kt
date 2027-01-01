// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.guice

import com.google.inject.Guice
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import ru.h1karo.sharecontrol.command.CommandAuthorizer
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.guice.MessagesModule
import ru.h1karo.sharecontrol.updates.RecordingCommandContext
import ru.h1karo.sharecontrol.updates.UpdateCheckService
import ru.h1karo.sharecontrol.updates.UpdateEnvironment
import ru.h1karo.sharecontrol.updates.UpdateMessageTestModule
import ru.h1karo.sharecontrol.updates.UpdateSettings
import ru.h1karo.sharecontrol.updates.command.UpdateCheckCommand
import ru.h1karo.sharecontrol.updates.lifecycle.UpdatesLifecycle
import ru.h1karo.sharecontrol.updates.release.Artifact
import ru.h1karo.sharecontrol.updates.release.PlatformVersion
import ru.h1karo.sharecontrol.updates.release.SelectionInput
import ru.h1karo.sharecontrol.updates.release.SelectionResult
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.logging.Logger

internal class UpdateScheduleRecoveryTest {
    private val input = SelectionInput(PlatformVersion("paper", "273"), "26.3", 25, "stable", "4.0.0")
    private val update = SelectionResult.Update("5.0.0", Artifact("ShareControl.jar", "a".repeat(64), 25, emptyList()))
    private val settings = UpdateSettings(intervalMinutes = 5)
    private val deliveries = LinkedBlockingQueue<Runnable>()
    private val platform = TestUpdatePlatform(deliveries::add)
    private val worker = Executors.newSingleThreadExecutor()
    private val entered = CountDownLatch(1)
    private val release = CountDownLatch(1)
    private var pauseAt = 3
    private var requests = 0

    private val logger = Logger.getAnonymousLogger()
    private val environment = UpdateEnvironment { input }
    private val service = UpdateCheckService(logger, worker, platform::enqueueDelivery, ::lookup)
    private val command = UpdateCheckCommand(environment, service, CommandAuthorizer())
    private val messages by lazy {
        Guice.createInjector(MessagesModule(), UpdateMessageTestModule()).getInstance(MessageService::class.java)
    }
    private val lifecycle by lazy { UpdatesLifecycle(environment, service, platform, messages, logger) }
    private val sender by lazy { RecordingCommandContext(messages) }

    @AfterEach
    fun stop() {
        release.countDown()
        lifecycle.stop()
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun retryPreservesCachedUpdateAndDelayedReplyUntilRefreshCompletes(notify: Boolean) {
        failRetirement(settings)
        completeManualCheck()

        reload(settings.copy(notifyOnJoin = notify))
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        assertSame(update, service.findCachedResult(input))
        val join = checkNotNull(platform.join)
        assertEquals(notify, join { true } != null)
        deliverManualReply()

        release.countDown()
        awaitWorker()
        assertSame(SelectionResult.NoCompatibleBuild, service.findCachedResult(input))
        assertEquals(3, requests)
    }

    @Test
    fun retrySharesRunningManualLookupAndDeliversBothResults() {
        pauseAt = 2
        failRetirement(settings)
        command.execute(sender, listOf("check"))
        assertTrue(entered.await(5, TimeUnit.SECONDS))

        reload(settings)
        reload(settings)
        release.countDown()
        awaitWorker()

        assertEquals(2, requests)
        assertEquals(1, platform.timers.size)
        assertEquals(2, deliveries.size)
        deliverManualReply()
        assertSame(update, service.findCachedResult(input))
    }

    @Test
    fun disabledRetryKeepsManualReplyAndRemainsIdle() {
        val disabled = UpdateSettings(backgroundChecks = false)
        failRetirement(disabled)
        completeManualCheck()

        reload(disabled)
        awaitWorker()
        assertTrue(platform.timers.isEmpty())
        assertEquals(2, requests)
        deliverManualReply()
        assertSame(update, service.findCachedResult(input))
    }

    @Test
    fun rejectedRetryRetainsPublishedNoticesAndManualWorkForLaterRecovery() {
        failRetirement(settings)
        completeManualCheck()
        platform.onRegister = { error("registration rejected") }
        val muted = settings.copy(notifyOnJoin = false)
        assertThrows(IllegalStateException::class.java) { reload(muted) }
        assertTrue(platform.timers.isEmpty())
        assertTrue(checkNotNull(platform.join).invoke { true } != null)

        platform.onRegister = {}
        reload(muted)
        assertEquals(1, platform.timers.size)
        deliverManualReply()
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun differentScheduleDiscardsCachedUpdateAndQueuedReply(interval: Boolean) {
        failRetirement(settings)
        completeManualCheck()
        val changed = if (interval) settings.copy(intervalMinutes = 9) else settings.copy(backgroundChecks = false)

        reload(changed)
        assertNull(service.findCachedResult(input))
        deliveries.remove().run()
        assertTrue(sender.replies.isEmpty())
    }

    private fun failRetirement(candidate: UpdateSettings) {
        lifecycle.start()
        awaitWorker()
        deliveries.remove().run()
        val failure = IllegalStateException("old timer")
        platform.onTimerClose = {
            platform.onTimerClose = {}
            throw failure
        }
        assertSame(failure, assertThrows(IllegalStateException::class.java) { reload(candidate) })
        assertNull(service.findCachedResult(input))
    }

    private fun reload(candidate: UpdateSettings) = checkNotNull(platform.configure).invoke(candidate)

    private fun completeManualCheck() {
        command.execute(sender, listOf("check"))
        awaitWorker()
        assertSame(update, service.findCachedResult(input))
        assertEquals(1, deliveries.size)
    }

    private fun deliverManualReply() {
        assertTrue(sender.replies.isEmpty())
        deliveries.forEach(Runnable::run)
        assertEquals(listOf("ShareControl update 5.0.0 is available: ShareControl.jar."), sender.replies)
    }

    private fun awaitWorker() {
        worker.submit {}.get(5, TimeUnit.SECONDS)
    }

    private fun lookup(selection: SelectionInput): SelectionResult {
        check(selection == input)
        requests++
        if (requests == pauseAt) {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
        }

        return if (requests == 2) update else SelectionResult.NoCompatibleBuild
    }
}
