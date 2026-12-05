// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.logging.Logger

/** Shares pending lookups for the same environment for one plugin enablement. */
internal class UpdateCheckService private constructor(
    private val logger: Logger,
    private val lookup: (SelectionInput) -> SelectionResult,
    private val executor: ExecutorService,
) : AutoCloseable {
    internal constructor(
        logger: Logger,
        lookup: (SelectionInput) -> SelectionResult,
    ) : this(logger, lookup, newExecutor())

    internal constructor(
        logger: Logger,
        executor: ExecutorService,
        lookup: (SelectionInput) -> SelectionResult,
    ) : this(logger, lookup, executor)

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

                inFlight[input] ?: startCheck(input)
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
        // Paper can close the plugin class loader as soon as disable returns.
        executor.close()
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
        if (closed) {
            return
        }

        val selection =
            try {
                lookupResult(input)
            } catch (failure: Error) {
                if (claimResult(input, result)) {
                    result.completeExceptionally(failure)
                }
                throw failure
            }

        if (claimResult(input, result)) {
            try {
                if (selection is SelectionResult.Unavailable) {
                    logger.warning("ShareControl update check failed: ${selection.reason}")
                }
            } finally {
                result.complete(selection)
            }
        }
    }

    // Either the worker publishes the result or close takes the request for cancellation.
    private fun claimResult(
        input: SelectionInput,
        result: CompletableFuture<SelectionResult>,
    ): Boolean = synchronized(lock) { inFlight.remove(input, result) }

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

    private companion object {
        fun newExecutor(): ExecutorService =
            Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("sharecontrol-update-", 0).factory())
    }
}
