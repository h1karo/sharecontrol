// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import java.util.concurrent.TimeUnit
import java.util.logging.Level
import java.util.logging.Logger

/** Bound distinct reports per minute across positions without retaining provider exceptions. */
internal class MarkStorageDiagnostics(
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private val reported = mutableSetOf<Incident>()
    private var started: Long? = null
    private var reporting = false

    @Suppress("TooGenericExceptionCaught")
    fun report(
        logger: Logger,
        operation: String,
        failure: Throwable?,
        level: Level = Level.WARNING,
    ) {
        if (reporting) {
            return
        }

        val cause = failure?.cause ?: failure
        val incident =
            Incident(
                operation,
                cause?.javaClass,
                cause?.stackTrace?.firstOrNull(),
                failure?.suppressed?.firstOrNull()?.javaClass,
                cause?.suppressed?.firstOrNull()?.javaClass,
            )
        refreshWindow()
        if (reported.size >= MAX_REPORTS || incident in reported) {
            return
        }

        reporting = true
        try {
            logger.log(level, "Cannot $operation.", failure)
            reported += incident
        } catch (diagnostic: RuntimeException) {
            if (failure != null && failure !== diagnostic && failure.suppressed.isEmpty()) {
                failure.addSuppressed(diagnostic)
            }
        } finally {
            reporting = false
        }
    }

    private fun refreshWindow() {
        val now = nanoTime()
        val start = started
        if (start == null || now - start >= TimeUnit.MINUTES.toNanos(1)) {
            reported.clear()
            started = now
        }
    }

    private data class Incident(
        val operation: String,
        val type: Class<out Throwable>?,
        val source: StackTraceElement?,
        val suppressed: Class<out Throwable>?,
        val suppressedOnCause: Class<out Throwable>?,
    )

    private companion object {
        const val MAX_REPORTS = 64
    }
}
