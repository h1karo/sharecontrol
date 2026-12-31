// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage

import java.util.logging.Level
import java.util.logging.Logger

/** Delay reentrant warnings while a slot or receipt is provisional. Primary reads have a longer scope. */
internal class BedRefundLog(
    private val logger: Logger,
) {
    private var deferred: ((() -> Unit) -> Unit)? = null

    fun <T> duringCredit(action: () -> T): T {
        if (deferred != null) {
            return action()
        }

        val reports = mutableListOf<() -> Unit>()
        deferred = { reports.add(it) }
        return try {
            action()
        } finally {
            deferred = null
            for (report in reports) {
                report()
            }
        }
    }

    fun report(
        level: Level,
        message: String,
        failure: Throwable? = null,
    ) {
        val collect = deferred
        if (collect == null) {
            publish(level, message, failure)
        } else {
            collect { publish(level, message, failure) }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun publish(
        level: Level,
        message: String,
        failure: Throwable?,
    ) {
        try {
            logger.log(level, message, failure)
        } catch (_: RuntimeException) {
            // A handler must not replace the cause of an incomplete rollback or undo a successful handoff.
        }
    }
}
