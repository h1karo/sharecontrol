// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import ru.h1karo.sharecontrol.updates.release.SelectionInput
import ru.h1karo.sharecontrol.updates.release.SelectionResult
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.logging.Logger

/**
 * Shares pending lookups for the same environment for one plugin enablement.
 * Owns a supplied executor immediately or creates one on the first request.
 */
internal class UpdateCheckService(
    private val logger: Logger,
    executor: ExecutorService? = null,
    private val delivery: Executor = Executor(Runnable::run),
    private val lookup: (SelectionInput) -> SelectionResult,
) : AutoCloseable {
    private val lock = Any()
    private val inFlight = mutableMapOf<SelectionInput, CompletableFuture<SelectionResult>>()
    private val completed = mutableMapOf<SelectionInput, SelectionResult>()

    private var executor = executor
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
        reply: (SelectionResult) -> Unit,
    ) {
        val requested = generation
        check(input).thenAccept { result -> deliver(requested) { reply(result) } }
    }

    private fun deliver(
        requested: Long,
        action: () -> Unit,
    ) {
        delivery.execute {
            if (generation == requested) {
                action()
            }
        }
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
        val (worker, pending) =
            synchronized(lock) {
                if (closed) {
                    return
                }

                closed = true
                executor to discardResults()
            }

        val cleanup = UpdateCleanup()
        cleanup.attempt { worker?.shutdownNow() }
        pending.forEach { request -> cleanup.attempt { request.cancel(false) } }
        // Paper can close the plugin class loader as soon as disable returns.
        cleanup.attempt { worker?.close() }
        cleanup.finish()
    }

    @Suppress("TooGenericExceptionCaught")
    private fun startCheck(input: SelectionInput): CompletableFuture<SelectionResult> {
        val worker = executor ?: newExecutor().also { executor = it }
        val result = CompletableFuture<SelectionResult>()
        inFlight[input] = result
        val requested = generation
        try {
            worker.execute { runCheck(input, result, requested) }
        } catch (failure: Throwable) {
            // Submission failed under the request lock. A retry must not join an unstarted lookup.
            inFlight.remove(input, result)
            throw failure
        }

        return result
    }

    @Suppress("TooGenericExceptionCaught")
    private fun runCheck(
        input: SelectionInput,
        result: CompletableFuture<SelectionResult>,
        requested: Long,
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
                    deliver(requested) { logger.warning("ShareControl update check failed: ${selection.reason}") }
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
