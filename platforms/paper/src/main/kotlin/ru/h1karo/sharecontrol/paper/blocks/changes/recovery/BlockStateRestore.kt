// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.changes.recovery

import org.bukkit.block.BlockState
import org.bukkit.block.data.BlockData
import org.bukkit.block.data.type.Bed

internal data class BlockStateRestore(
    val previous: BlockState,
    val applied: BlockData,
) {
    fun matches(): Boolean {
        val current = previous.block.blockData
        // A sleeper can change occupancy between placement and settlement without replacing the bed.
        return if (applied is Bed && current is Bed) {
            current.material == applied.material && current.part == applied.part && current.facing == applied.facing
        } else {
            current == applied
        }
    }
}
