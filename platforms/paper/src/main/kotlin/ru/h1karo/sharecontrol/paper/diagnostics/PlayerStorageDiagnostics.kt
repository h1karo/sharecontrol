// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.diagnostics

import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Limits repeated warnings on the player event thread without retaining exceptions or saved data. */
internal class PlayerStorageDiagnostics(
    private val time: TimeSource = TimeSource.Monotonic,
    private val logger: () -> Logger,
) {
    private val recent = linkedMapOf<Incident, TimeMark>()

    fun report(
        operation: String,
        id: UUID,
        failure: Exception,
        rollback: RuntimeException? = null,
        recovery: String = "the previous state",
    ) {
        val incident = Incident(operation, id, failureFingerprint(failure), rollback?.let(::failureFingerprint))
        report(incident, failure, rollback, recovery)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun report(
        incident: Incident,
        failure: Exception,
        rollback: RuntimeException?,
        recovery: String,
    ) {
        expireWarnings()
        if (incident in recent) {
            return
        }

        // Reserve before invoking handlers, which may call back into storage.
        recent[incident] = time.markNow()
        try {
            val suffix = if (rollback == null) "" else " Restoring $recovery also failed."
            val diagnostic =
                if (rollback == null || rollback === failure) {
                    failure
                } else {
                    // Providers may reuse an exception. Attach rollback evidence to this attempt only.
                    IllegalStateException("Player storage operation failed", failure).apply { addSuppressed(rollback) }
                }
            logger().log(Level.WARNING, "Cannot ${incident.operation} for ${incident.player}.$suffix", diagnostic)
        } catch (_: RuntimeException) {
            // A broken logging handler must neither change recovery nor consume the next attempt.
            recent.remove(incident)
        }
    }

    // Entries are inserted in time order. Never evict a live warning because another player failed.
    private fun expireWarnings() {
        val entries = recent.values.iterator()
        while (entries.hasNext()) {
            val warning = entries.next()
            if (warning.elapsedNow() < 1.minutes) {
                break
            }

            entries.remove()
        }
    }

    private data class Incident(
        val operation: String,
        val player: UUID,
        val failure: String,
        val rollback: String?,
    )
}
