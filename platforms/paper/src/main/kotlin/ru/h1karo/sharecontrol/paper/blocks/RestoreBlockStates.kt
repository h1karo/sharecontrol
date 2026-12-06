// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.block.BlockState
import org.bukkit.block.data.BlockData
import java.util.logging.Level
import java.util.logging.Logger

/** Reverts states still owned by the operation without starting physics or giving out drops. */
internal class RestoreBlockStates(
    private val logger: Logger,
) {
    operator fun invoke(
        remaining: MutableList<BlockStateRestore>,
        reason: String,
    ): Boolean {
        if (remaining.isEmpty()) {
            return true
        }

        val positions = remaining.map { it.previous.block.position() }
        // Retire finished positions. A retry must leave later writes to those positions alone.
        remaining.removeAll { target -> !target.matches() || restore(target.previous) }
        val restored = remaining.isEmpty()
        if (restored) {
            logger.warning("Reverted the block operation at $positions ($reason).")
        } else {
            logger.severe("Cannot restore all block states at $positions ($reason).")
        }

        return restored
    }

    @Suppress("TooGenericExceptionCaught")
    private fun restore(previous: BlockState): Boolean =
        try {
            previous.update(true, false) && previous.block.blockData == previous.blockData
        } catch (failure: RuntimeException) {
            logger.log(Level.SEVERE, "Cannot restore the block at ${previous.block.position()}.", failure)
            false
        }
}

internal data class BlockStateRestore(
    val previous: BlockState,
    val applied: BlockData,
) {
    fun matches(): Boolean = previous.block.blockData == applied
}
