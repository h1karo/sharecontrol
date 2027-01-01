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
        private val publication = BedCleanupPublication()
        private var deferOnly = false
        private val remaining = targets.toMutableList()
        val counterpart: Block get() = structure.counterpart

        /** Reserve the original pair or throw [ReservationException] without scheduling settlement. */
        fun reserve(finish: () -> Boolean) = pending.reserve(structure.parts, finish)

        /** Keep the reservation until restoration, conditional cleanup or confirmed chunk deferral completes. */
        fun settle(
            checkedMark: BlockMark,
            removalConfirmed: Boolean,
        ): Boolean {
            if (deferOnly) {
                return cleanup.defer(publication, structure.parts, checkedMark, retireCounterpart = !removalConfirmed)
            }

            return if (!removalConfirmed && canRestore()) {
                restore.settle(remaining, "bed removal was not confirmed")
            } else {
                clearOrDefer(checkedMark, removalConfirmed)
            }
        }

        private fun canRestore(): Boolean =
            remaining.all { target ->
                val previous = target.previous
                target.matches() || previous.block.blockData == previous.blockData
            }

        private fun clearOrDefer(
            checkedMark: BlockMark,
            removalConfirmed: Boolean,
        ): Boolean {
            val blocks = structure.parts
            val outcome = cleanup.clear(blocks, checkedMark, retireCounterpart = !removalConfirmed)
            return when {
                outcome == BedMarkCleanup.Outcome.CLEARED -> {
                    true
                }

                !removalConfirmed && outcome == BedMarkCleanup.Outcome.INTACT && blocks.all { it.type.isAir } -> {
                    restore.settle(remaining, "cannot clear bed marks")
                }

                else -> {
                    deferOnly = true
                    cleanup.defer(publication, blocks, checkedMark, retireCounterpart = !removalConfirmed)
                }
            }
        }
    }
}
