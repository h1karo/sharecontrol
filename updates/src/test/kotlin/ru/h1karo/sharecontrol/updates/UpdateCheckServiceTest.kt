// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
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
        val selected = SelectionResult.Current("3.0.0")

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
    fun distinctInputsCanFinishIndependently() {
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val firstResult = SelectionResult.Current("3.0.0")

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
        val selected = SelectionResult.Current("3.0.0")

        UpdateCheckService(Logger.getAnonymousLogger()) {
            if (calls.incrementAndGet() == 1) {
                throw IOException("Fixture source unavailable")
            }

            selected
        }.use { service ->
            val failure = service.check(input).toCompletableFuture().get(5, TimeUnit.SECONDS)
            assertEquals(SelectionResult.Unavailable("Fixture source unavailable"), failure)

            val retry = service.check(input).toCompletableFuture().get(5, TimeUnit.SECONDS)
            assertEquals(selected, retry)
            assertEquals(2, calls.get())
        }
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

            SelectionResult.Current("3.0.0")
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
