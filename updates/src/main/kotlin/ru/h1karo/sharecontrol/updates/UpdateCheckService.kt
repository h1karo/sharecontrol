// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.Executor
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
    private val completed = mutableMapOf<SelectionInput, SelectionResult>()

    private var closed = false

    @Volatile
    private var generation = 0L

    fun check(input: SelectionInput): CompletionStage<SelectionResult> {
        val result =
            synchronized(lock) {
                if (closed) {
                    return CompletableFuture.failedStage(CancellationException("Update check service stopped"))
                }

                inFlight[input]?.takeUnless { it.isDone } ?: startCheck(input)
            }

        return result.minimalCompletionStage()
    }

    /** Check validity on the server thread, including replies queued just before a reload. */
    fun checkAndDeliver(
        input: SelectionInput,
        delivery: Executor,
        reply: (SelectionResult) -> Unit,
    ) {
        val requested = generation
        check(input).thenAcceptAsync({ result ->
            if (generation == requested) {
                reply(result)
            }
        }, delivery)
    }

    fun cached(input: SelectionInput): SelectionResult? = synchronized(lock) { completed[input] }

    fun invalidate() {
        val pending = synchronized(lock) { discardResults() }
        pending.forEach { it.cancel(false) }
    }

    private fun discardResults(): List<CompletableFuture<SelectionResult>> {
        generation++
        completed.clear()
        val requests = inFlight.values.toList()
        inFlight.clear()
        return requests
    }

    override fun close() {
        val pending =
            synchronized(lock) {
                if (closed) {
                    return
                }

                closed = true
                discardResults()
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
        if (result.isDone) {
            return
        }

        val selection =
            try {
                lookupResult(input)
            } catch (failure: Error) {
                if (synchronized(lock) { inFlight.remove(input, result) }) {
                    result.completeExceptionally(failure)
                }
                throw failure
            }

        if (publish(input, result, selection)) {
            try {
                if (selection is SelectionResult.Unavailable) {
                    logger.warning("ShareControl update check failed: ${selection.reason}")
                }
            } finally {
                // Keep the request cancellable until its consumers can observe completion.
                result.complete(selection)
                synchronized(lock) { inFlight.remove(input, result) }
            }
        }
    }

    // Check identity and publish atomically so a replaced request cannot overwrite a newer result.
    private fun publish(
        input: SelectionInput,
        result: CompletableFuture<SelectionResult>,
        selection: SelectionResult,
    ): Boolean =
        synchronized(lock) {
            val owned = inFlight[input] === result
            if (owned) {
                completed[input] = selection
            }

            owned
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

    private companion object {
        fun newExecutor(): ExecutorService =
            Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("sharecontrol-update-", 0).factory())
    }
}
