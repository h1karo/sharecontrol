// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.Executors

/** Shares pending lookups for the same environment for one plugin enablement. */
internal class UpdateCheckService(
    private val lookup: (SelectionInput) -> SelectionResult,
) : AutoCloseable {
    private val executor =
        Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("sharecontrol-update-", 0).factory())
    private val lock = Any()
    private val inFlight = mutableMapOf<SelectionInput, CompletableFuture<SelectionResult>>()

    @Volatile
    private var closed = false

    fun check(input: SelectionInput): CompletionStage<SelectionResult> {
        val result =
            synchronized(lock) {
                if (closed) {
                    return CompletableFuture.failedStage(CancellationException("Update check service stopped"))
                }

                val pending = inFlight[input]?.takeUnless { it.isDone }
                pending ?: startCheck(input)
            }

        return result.minimalCompletionStage()
    }

    override fun close() {
        val pending =
            synchronized(lock) {
                if (closed) {
                    return
                }

                closed = true
                val requests = inFlight.values.toList()
                inFlight.clear()
                requests
            }

        executor.shutdownNow()
        pending.forEach { it.cancel(false) }
    }

    private fun startCheck(input: SelectionInput): CompletableFuture<SelectionResult> {
        val result = CompletableFuture<SelectionResult>()
        inFlight[input] = result
        executor.execute { runCheck(input, result) }
        return result
    }

    @Suppress("TooGenericExceptionCaught")
    private fun runCheck(
        input: SelectionInput,
        result: CompletableFuture<SelectionResult>,
    ) {
        try {
            if (closed) {
                return
            }

            val selection = lookupResult(input)
            if (!closed) {
                result.complete(selection)
            }
        } catch (failure: Error) {
            if (!closed) {
                result.completeExceptionally(failure)
            }

            throw failure
        } finally {
            synchronized(lock) {
                inFlight.remove(input, result)
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun lookupResult(input: SelectionInput): SelectionResult =
        try {
            lookup(input)
        } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            SelectionResult.Unavailable(failure.message ?: "Update check interrupted")
        } catch (failure: Exception) {
            SelectionResult.Unavailable(failure.message ?: "Update check failed")
        }
}
