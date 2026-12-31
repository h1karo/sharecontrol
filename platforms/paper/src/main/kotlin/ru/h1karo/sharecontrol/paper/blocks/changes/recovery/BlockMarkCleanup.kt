// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.changes.recovery

import org.bukkit.block.Block
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkConflictException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkUnavailableException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockChanges
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.ReservationException
import ru.h1karo.sharecontrol.paper.blocks.position.position
import java.util.logging.Level
import java.util.logging.Logger

internal class BlockMarkCleanup(
    private val logger: Logger,
    private val marks: BlockMarks,
    private val pending: PendingBlockChanges,
) {
    /** Reserve [block] for conditional cleanup or throw [ReservationException] before any work is queued. */
    fun queue(
        block: Block,
        expectedMark: BlockMark,
        confirmed: () -> Boolean,
    ) {
        val position = block.position()
        var retries = 0
        pending.reserve(listOf(block)) {
            val removed = confirmed()
            if (!removed) {
                return@reserve true
            }

            try {
                marks.clearBlockMark(position, expectedMark)
                true
            } catch (_: BlockMarkConflictException) {
                true
            } catch (failure: BlockMarkUnavailableException) {
                if (retries == 0) {
                    logger.log(Level.WARNING, "Cannot clear the previous mark at $position. Retrying.", failure)
                }

                retries++
                if (retries > CLEAR_RETRIES) {
                    logger.warning("Could not clear the previous mark at $position after $CLEAR_RETRIES retries.")
                }

                retries > CLEAR_RETRIES
            }
        }
    }

    private companion object {
        const val CLEAR_RETRIES = 3
    }
}
