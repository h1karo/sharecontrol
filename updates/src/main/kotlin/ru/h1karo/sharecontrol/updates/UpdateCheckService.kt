// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import ru.h1karo.sharecontrol.updates.release.SelectionInput
import ru.h1karo.sharecontrol.updates.release.SelectionResult
import ru.h1karo.sharecontrol.updates.release.SelectionResult.Completed
import ru.h1karo.sharecontrol.updates.release.SelectionResult.Unavailable
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.logging.Level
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
    private val inFlight = mutableMapOf<SelectionInput, CompletableFuture<Completed>>()
    private val completed = mutableMapOf<SelectionInput, Completed>()

    private var executor = executor
    private var closed = false

    @Volatile
    private var generation = 0L

    fun check(input: SelectionInput): CompletionStage<Completed> {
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
        reply: (Completed) -> Unit,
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

    fun findCachedResult(input: SelectionInput): Completed? = synchronized(lock) { completed[input] }

    fun invalidate() {
        val pending = synchronized(lock) { discardResults() }
        pending.forEach { it.cancel(false) }
    }

    private fun discardResults(): List<CompletableFuture<Completed>> {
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
    private fun startCheck(input: SelectionInput): CompletableFuture<Completed> {
        val worker = executor ?: newExecutor().also { executor = it }
        val result = CompletableFuture<Completed>()
        inFlight[input] = result
        val requested = generation
        try {
            worker.execute {
                if (!result.isDone) {
                    runCheck(input, result, requested)
                }
            }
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
        result: CompletableFuture<Completed>,
        requested: Long,
    ) {
        val selection =
            try {
                lookup(input)
            } catch (failure: InterruptedException) {
                Thread.currentThread().interrupt()
                abort(input, result, failure)
                return
            } catch (failure: CancellationException) {
                abort(input, result, failure)
                return
            } catch (failure: Exception) {
                Unavailable(Unavailable.Category.UNEXPECTED, failure)
            } catch (failure: Error) {
                abort(input, result, failure)
                throw failure
            }

        finish(input, result, requested, selection)
    }

    private fun abort(
        input: SelectionInput,
        result: CompletableFuture<Completed>,
        failure: Throwable,
    ) {
        val owned = synchronized(lock) { inFlight.remove(input, result) }
        if (owned) {
            result.completeExceptionally(failure)
        }
    }

    private fun finish(
        input: SelectionInput,
        result: CompletableFuture<Completed>,
        requested: Long,
        selection: SelectionResult,
    ) {
        val outcome =
            when (selection) {
                is Completed -> selection
                is Unavailable -> SelectionResult.SourceUnavailable
            }

        // Check identity and publish atomically so a replaced request cannot overwrite a newer result.
        synchronized(lock) {
            if (inFlight[input] !== result) {
                return
            }

            completed[input] = outcome
        }

        try {
            if (selection is Unavailable) {
                deliver(requested) {
                    val message = "ShareControl update check failed: ${selection.category}"
                    logger.log(Level.WARNING, message, selection.cause)
                }
            }
        } finally {
            // Keep the request cancellable until its consumers can observe completion.
            result.complete(outcome)
            synchronized(lock) { inFlight.remove(input, result) }
        }
    }

    private companion object {
        fun newExecutor(): ExecutorService =
            Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("sharecontrol-update-", 0).factory())
    }
}
