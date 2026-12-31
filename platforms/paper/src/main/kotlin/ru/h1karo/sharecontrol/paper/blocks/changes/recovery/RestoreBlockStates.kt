// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.changes.recovery

import org.bukkit.block.BlockState
import ru.h1karo.sharecontrol.paper.blocks.diagnostics.MarkStorageDiagnostics
import ru.h1karo.sharecontrol.paper.blocks.position.position
import java.util.logging.Level
import java.util.logging.Logger

/** Reverts states still owned by the operation without starting physics or giving out drops. */
internal class RestoreBlockStates(
    private val logger: Logger,
) {
    private val failures = MarkStorageDiagnostics()

    /** Retire restored and replaced targets. A false result leaves only unresolved targets for retry. */
    fun settle(
        remaining: MutableList<BlockStateRestore>,
        reason: String,
    ): Boolean {
        if (remaining.isEmpty()) {
            return true
        }

        val positions = remaining.map { it.previous.block.position() }
        // Retire finished positions. A retry must leave later writes to those positions alone.
        val targets = remaining.iterator()
        while (targets.hasNext()) {
            val target = targets.next()
            if (target.matches()) {
                val restored = restore(target.previous)
                if (!restored) {
                    continue
                }
            }

            targets.remove()
        }

        val restored = remaining.isEmpty()
        if (restored) {
            logger.warning("Reverted the block operation at $positions ($reason).")
        } else {
            failures.report(logger, "restore all block states at $positions ($reason)", null, Level.SEVERE)
        }

        return restored
    }

    @Suppress("TooGenericExceptionCaught")
    private fun restore(previous: BlockState): Boolean =
        try {
            val updated = previous.update(true, false)
            updated && previous.block.blockData == previous.blockData
        } catch (failure: RuntimeException) {
            failures.report(logger, "restore the block at ${previous.block.position()}", failure, Level.SEVERE)
            false
        }
}
