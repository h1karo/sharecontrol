// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.storage.profiles

import java.security.MessageDigest
import java.util.IdentityHashMap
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
    ) {
        val incident = Incident(operation, id, site(failure), rollback?.let(::site))
        report(incident, failure, rollback)
    }

    fun reportTemporaryItems(
        id: UUID,
        failure: RuntimeException,
    ) {
        // A later failure to restore slots or archive inputs is a distinct recovery incident.
        val sites = failure.suppressed.map(::site)
        val recovery = sites.distinct().joinToString()
        val incident = Incident("preserve temporary profile items", id, site(failure), recovery)
        report(incident, failure, null)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun report(
        incident: Incident,
        failure: Exception,
        rollback: RuntimeException?,
    ) {
        expireWarnings()
        if (incident in recent) {
            return
        }

        // Reserve before invoking handlers, which may call back into storage.
        recent[incident] = time.markNow()
        try {
            val recovery = if (rollback == null) "" else " Restoring the previous bytes also failed."
            val diagnostic =
                if (rollback == null || rollback === failure) {
                    failure
                } else {
                    // Providers may reuse an exception. Attach rollback evidence to this attempt only.
                    IllegalStateException("Profile checkpoint failed", failure).apply { addSuppressed(rollback) }
                }
            logger().log(Level.WARNING, "Cannot ${incident.operation} for ${incident.player}.$recovery", diagnostic)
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

    @Suppress("TooGenericExceptionCaught")
    private fun site(failure: Throwable): String =
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val visited = IdentityHashMap<Throwable, Boolean>()
            var cause: Throwable? = failure
            while (cause != null && visited.put(cause, true) == null) {
                val detail = cause.message
                val frame = cause.stackTrace.firstOrNull()
                digest.update("${cause.javaClass.name}:$frame:${detail?.length}:$detail".toByteArray())
                cause = cause.cause
            }

            digest.digest().toHexString()
        } catch (_: RuntimeException) {
            failure.javaClass.name
        }

    private data class Incident(
        val operation: String,
        val player: UUID,
        val failure: String,
        val rollback: String?,
    )
}
