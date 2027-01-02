// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import ru.h1karo.sharecontrol.updates.github.GitHubReleaseClient
import ru.h1karo.sharecontrol.updates.release.PlatformVersion
import ru.h1karo.sharecontrol.updates.release.SelectionInput
import ru.h1karo.sharecontrol.updates.release.SelectionResult
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger

internal class UpdateCheckServiceTest {
    private val input =
        SelectionInput(
            platform = PlatformVersion(type = "paper", version = "273"),
            minecraftVersion = "26.3",
            javaFeature = 25,
            channel = "stable",
            installedVersion = "3.0.0",
        )

    @Test
    fun sharesAnInFlightCheckOutsideTheCallingThread() {
        val caller = Thread.currentThread()
        val worker = AtomicReference<Thread>()
        val calls = AtomicInteger()
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val selected = SelectionResult.Current(installedVersion = "3.0.0", compatibleVersion = "3.0.0")

        UpdateCheckService(Logger.getAnonymousLogger()) {
            calls.incrementAndGet()
            worker.set(Thread.currentThread())
            started.countDown()
            assertTrue(finish.await(5, TimeUnit.SECONDS))
            selected
        }.use { service ->
            val startup = service.check(input).toCompletableFuture()
            assertTrue(started.await(5, TimeUnit.SECONDS))

            val abandoned = service.check(input).toCompletableFuture()
            assertTrue(abandoned.cancel(false))

            val command = service.check(input.copy()).toCompletableFuture()
            assertNotSame(caller, worker.get())
            assertEquals(1, calls.get())

            finish.countDown()
            assertEquals(selected, startup.get(5, TimeUnit.SECONDS))
            assertEquals(selected, command.get(5, TimeUnit.SECONDS))
            assertEquals(1, calls.get())
        }
    }

    @Test
    fun completedResultsAreIsolatedByEverySelectionField() {
        val changes =
            listOf(
                input.copy(platform = input.platform.copy(version = "274")),
                input.copy(platform = input.platform.copy(type = "fabric")),
                input.copy(minecraftVersion = "26.4"),
                input.copy(javaFeature = 26),
                input.copy(installedVersion = "4.0.0"),
                input.copy(channel = "preview"),
            )
        val selected = SelectionResult.Current(installedVersion = "3.0.0", compatibleVersion = "3.0.0")
        UpdateCheckService(Logger.getAnonymousLogger()) { selected }.use { service ->
            service.check(input).toCompletableFuture().get(5, TimeUnit.SECONDS)
            assertEquals(selected, service.findCachedResult(input.copy()))
            changes.forEach { assertNull(service.findCachedResult(it)) }

            service.invalidate()
            assertNull(service.findCachedResult(input))
        }
    }

    @Test
    fun obsoleteCompletionCannotReplaceANewerResultForTheSameInput() {
        val first = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val calls = AtomicInteger()
        val executor = Executors.newFixedThreadPool(2)
        UpdateCheckService(Logger.getAnonymousLogger(), executor) {
            if (calls.incrementAndGet() == 1) {
                first.countDown()
                assertTrue(finish.await(5, TimeUnit.SECONDS))
                SelectionResult.NoCompatibleBuild
            } else {
                SelectionResult.Current(installedVersion = "3.0.0", compatibleVersion = "3.0.0")
            }
        }.use { service ->
            val old = service.check(input).toCompletableFuture()
            assertTrue(first.await(5, TimeUnit.SECONDS))
            service.invalidate()
            assertTrue(old.isCompletedExceptionally)

            val current = service.check(input).toCompletableFuture().get(5, TimeUnit.SECONDS)
            finish.countDown()
            executor.shutdown()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
            assertEquals(SelectionResult.Current(installedVersion = "3.0.0", compatibleVersion = "3.0.0"), current)
            assertEquals(current, service.findCachedResult(input))
        }
    }

    @Test
    fun distinctInputsCanFinishIndependently() {
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val firstResult = SelectionResult.Current(installedVersion = "3.0.0", compatibleVersion = "3.0.0")

        UpdateCheckService(Logger.getAnonymousLogger()) { request ->
            if (request.platform == input.platform) {
                started.countDown()
                assertTrue(finish.await(5, TimeUnit.SECONDS))
                firstResult
            } else {
                SelectionResult.NoCompatibleBuild
            }
        }.use { service ->
            val first = service.check(input).toCompletableFuture()
            assertTrue(started.await(5, TimeUnit.SECONDS))

            val otherPlatform = input.platform.copy(version = "274")
            val second = service.check(input.copy(platform = otherPlatform)).toCompletableFuture()
            assertEquals(SelectionResult.NoCompatibleBuild, second.get(5, TimeUnit.SECONDS))

            finish.countDown()
            assertEquals(firstResult, first.get(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun aCompletedFailureDoesNotPreventTheNextCheck() {
        val calls = AtomicInteger()
        val selected = SelectionResult.Current(installedVersion = "3.0.0", compatibleVersion = "3.0.0")

        UpdateCheckService(Logger.getAnonymousLogger()) {
            if (calls.incrementAndGet() == 1) {
                throw IOException("Fixture source unavailable")
            }

            selected
        }.use { service ->
            val failure = service.check(input).toCompletableFuture().get(5, TimeUnit.SECONDS)
            assertEquals(SelectionResult.SourceUnavailable, failure)

            val retry = service.check(input).toCompletableFuture().get(5, TimeUnit.SECONDS)
            assertEquals(selected, retry)
            assertEquals(2, calls.get())
        }
    }

    @Test
    fun cancellationAndInterruptionLeaveThePreviousResultAndAllowRetry() {
        val cancelled = CancellationException("cancelled")
        val interrupted = InterruptedException("interrupted")
        val calls = AtomicInteger()
        val client =
            GitHubReleaseClient {
                when (calls.incrementAndGet()) {
                    2 -> throw cancelled
                    3 -> throw interrupted
                    else -> "[]"
                }
            }
        val deliveries = AtomicInteger()
        val flags = LinkedBlockingQueue<Boolean>()
        val worker = recordingWorker(flags)
        val logger = Logger.getAnonymousLogger()
        val service = UpdateCheckService(logger, worker, { deliveries.incrementAndGet() }, client::check)
        service.use {
            val previous = it.check(input).toCompletableFuture().get(5, TimeUnit.SECONDS)
            assertSame(SelectionResult.NoCompatibleBuild, previous)

            for (cause in listOf(cancelled, interrupted)) {
                val request = it.check(input).toCompletableFuture()
                val failure = assertThrows<ExecutionException> { request.get(5, TimeUnit.SECONDS) }
                assertSame(cause, failure.cause)
                assertSame(previous, it.findCachedResult(input))
            }

            assertSame(previous, it.check(input).toCompletableFuture().get(5, TimeUnit.SECONDS))
            assertEquals(4, calls.get())
            assertEquals(listOf(false, false, true, false), List(4) { flags.poll(5, TimeUnit.SECONDS) })
            assertEquals(0, deliveries.get())
        }
    }

    private fun recordingWorker(flags: LinkedBlockingQueue<Boolean>): ExecutorService {
        val pool = Executors.newSingleThreadExecutor()
        return object : ExecutorService by pool {
            override fun execute(command: Runnable) {
                pool.execute {
                    command.run()
                    flags.add(Thread.currentThread().isInterrupted)
                }
            }
        }
    }

    @Test
    fun invalidationCancelsAReplyWhileItsFailureIsBeingLogged() {
        val logging = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val logger = Logger.getAnonymousLogger()
        logger.addHandler(
            object : Handler() {
                override fun publish(record: LogRecord) {
                    logging.countDown()
                    assertTrue(finish.await(5, TimeUnit.SECONDS))
                }

                override fun flush() = Unit

                override fun close() = Unit
            },
        )

        val executor = Executors.newSingleThreadExecutor()
        UpdateCheckService(logger, executor) { throw IOException("offline") }.use { service ->
            val pending = service.check(input).toCompletableFuture()
            try {
                assertTrue(logging.await(5, TimeUnit.SECONDS))
                service.invalidate()
                assertTrue(pending.isCompletedExceptionally)
                assertNull(service.findCachedResult(input))
            } finally {
                finish.countDown()
            }

            executor.shutdown()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun shutdownFailureStillCancelsRequestsAndClosesTheWorker() {
        val worker = Executors.newSingleThreadExecutor()
        val failure = IllegalStateException("shutdown failed")
        val executor =
            object : ExecutorService by worker {
                override fun shutdownNow(): MutableList<Runnable> = throw failure
            }
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val service =
            UpdateCheckService(Logger.getAnonymousLogger(), executor) {
                started.countDown()
                assertTrue(finish.await(5, TimeUnit.SECONDS))
                SelectionResult.NoCompatibleBuild
            }
        val request = service.check(input).toCompletableFuture()
        request.whenComplete { _, _ -> finish.countDown() }

        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertEquals(failure, assertThrows<IllegalStateException> { service.close() })
            assertTrue(request.isCompletedExceptionally)
            assertTrue(worker.isTerminated)
        } finally {
            finish.countDown()
            worker.shutdownNow()
        }
    }

    @Test
    fun closingBeforeTheFirstRequestStillTerminatesTheSuppliedExecutor() {
        val executor = Executors.newSingleThreadExecutor()
        UpdateCheckService(Logger.getAnonymousLogger(), executor) { error("Unexpected lookup") }.close()

        assertTrue(executor.isTerminated)
    }

    @Test
    fun stoppingAnIdleServiceRejectsLaterRequests() {
        val service = UpdateCheckService(Logger.getAnonymousLogger()) { error("Unexpected lookup") }
        service.close()

        val rejected = service.check(input).toCompletableFuture()
        val failure = assertThrows<ExecutionException> { rejected.get(5, TimeUnit.SECONDS) }
        assertInstanceOf(CancellationException::class.java, failure.cause)
        assertNull(service.findCachedResult(input))
    }

    @Test
    fun closingInterruptsTheLookupAndCancelsPendingAndSubsequentChecks() {
        val calls = AtomicInteger()
        val deliveries = AtomicInteger()
        val started = CountDownLatch(1)
        val interrupted = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val allowWorkerExit = CountDownLatch(1)

        UpdateCheckService(Logger.getAnonymousLogger()) {
            calls.incrementAndGet()
            started.countDown()

            try {
                assertTrue(finish.await(5, TimeUnit.SECONDS))
            } catch (failure: InterruptedException) {
                interrupted.countDown()
                assertTrue(allowWorkerExit.await(10, TimeUnit.SECONDS))
                throw failure
            }

            SelectionResult.Current(installedVersion = "3.0.0", compatibleVersion = "3.0.0")
        }.use { service ->
            val pending =
                service
                    .check(input)
                    .thenAccept {
                        deliveries.incrementAndGet()
                    }.toCompletableFuture()
            assertTrue(started.await(5, TimeUnit.SECONDS))

            val closing = CompletableFuture.runAsync { service.close() }
            try {
                assertTrue(interrupted.await(5, TimeUnit.SECONDS))
                val cancellation = assertThrows<ExecutionException> { pending.get(5, TimeUnit.SECONDS) }
                assertInstanceOf(CancellationException::class.java, cancellation.cause)
                assertThrows<TimeoutException> { closing.get(1, TimeUnit.SECONDS) }
            } finally {
                allowWorkerExit.countDown()
            }

            closing.get(5, TimeUnit.SECONDS)

            service.close()
            assertEquals(0L, interrupted.count)

            val next = service.check(input).toCompletableFuture()
            val rejected = assertThrows<ExecutionException> { next.get(5, TimeUnit.SECONDS) }
            assertInstanceOf(CancellationException::class.java, rejected.cause)
            assertEquals(1, calls.get())
            assertEquals(0, deliveries.get())
        }
    }
}
