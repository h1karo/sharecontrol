// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.mining

import org.bukkit.Material
import org.bukkit.block.Block
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.paper.blocks.beds.BedOriginReader
import ru.h1karo.sharecontrol.paper.blocks.beds.BedStructure
import ru.h1karo.sharecontrol.paper.blocks.changes.recovery.BlockStateRestore
import ru.h1karo.sharecontrol.paper.blocks.changes.recovery.RestoreBlockStates
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockChanges
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.ReservationException

internal class BedBlockMining(
    private val pending: PendingBlockChanges,
    private val restore: RestoreBlockStates,
    private val cleanup: BedMarkCleanup,
) {
    /** Capture both halves before a permission callback can change the world. */
    fun prepare(bed: BedOriginReader.Result.Marked): Attempt {
        val air = Material.AIR.createBlockData()
        val targets = bed.structure.parts.map { BlockStateRestore(it.state, air) }
        return Attempt(bed.structure, targets)
    }

    inner class Attempt(
        private val structure: BedStructure,
        targets: List<BlockStateRestore>,
    ) {
        private val remaining = targets.toMutableList()
        val counterpart: Block get() = structure.counterpart

        /** Reserve the original pair or throw [ReservationException] without scheduling settlement. */
        fun reserve(finish: () -> Boolean) = pending.reserve(structure.parts, finish)

        /** Keep the reservation until restoration, conditional cleanup or durable deferral completes. */
        fun settle(
            checkedMark: BlockMark,
            removalConfirmed: Boolean,
        ): Boolean {
            val blocks = structure.parts
            val canRestore = remaining.all { it.matches() || it.previous.block.blockData == it.previous.blockData }
            if (!removalConfirmed && canRestore) {
                return restore.settle(remaining, "bed removal was not confirmed")
            }

            val cleared = cleanup.clear(blocks, checkedMark, retireCounterpart = !removalConfirmed)
            return when {
                cleared -> true
                blocks.all { it.type.isAir } -> restore.settle(remaining, "cannot clear bed marks")
                else -> cleanup.defer(blocks, checkedMark, retireCounterpart = !removalConfirmed)
            }
        }
    }
}
