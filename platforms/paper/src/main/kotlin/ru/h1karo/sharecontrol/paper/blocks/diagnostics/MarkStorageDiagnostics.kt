// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.diagnostics

import ru.h1karo.sharecontrol.paper.diagnostics.failureFingerprint
import java.util.concurrent.TimeUnit
import java.util.logging.Level
import java.util.logging.Logger

/** Bound each category per minute so routine retries cannot exhaust the failure or quarantine budget. */
internal class MarkStorageDiagnostics(
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private val failures = mutableSetOf<Incident>()
    private val quarantine = mutableSetOf<Incident>()
    private val retries = mutableSetOf<Incident>()
    private var started: Long? = null
    private var reporting = false

    fun report(
        logger: Logger,
        operation: String,
        failure: Throwable?,
        level: Level = Level.WARNING,
    ) = log(logger, "Cannot $operation.", failure, level, failures)

    fun warnQuarantine(
        logger: Logger,
        message: String,
    ) = log(logger, message, null, Level.WARNING, quarantine)

    fun warnRetry(
        logger: Logger,
        message: String,
    ) = log(logger, message, null, Level.WARNING, retries)

    @Suppress("TooGenericExceptionCaught")
    private fun log(
        logger: Logger,
        message: String,
        failure: Throwable?,
        level: Level,
        reported: MutableSet<Incident>,
    ) {
        if (reporting) {
            return
        }

        val incident = Incident(message, failure?.let(::failureFingerprint))
        refreshWindow()
        if (reported.size >= MAX_REPORTS || incident in reported) {
            return
        }

        reporting = true
        try {
            logger.log(level, message, failure)
            reported += incident
        } catch (_: RuntimeException) {
            // Leave this incident eligible for retry without changing a provider-owned exception.
        } finally {
            reporting = false
        }
    }

    private fun refreshWindow() {
        val now = nanoTime()
        val start = started
        if (start == null || now - start >= TimeUnit.MINUTES.toNanos(1)) {
            failures.clear()
            quarantine.clear()
            retries.clear()
            started = now
        }
    }

    private data class Incident(
        val operation: String,
        val failure: String?,
    )

    private companion object {
        const val MAX_REPORTS = 64
    }
}
