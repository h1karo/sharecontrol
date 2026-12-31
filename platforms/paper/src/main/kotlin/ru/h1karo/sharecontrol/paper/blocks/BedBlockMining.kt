// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.Material
import org.bukkit.block.Block
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.paper.blocks.changes.PendingBlockChanges
import ru.h1karo.sharecontrol.paper.blocks.position.position

internal class BedBlockMining(
    private val batches: BlockMarkBatches,
    private val pending: PendingBlockChanges,
    private val restore: RestoreBlockStates,
    private val cleanup: BedMarkCleanup,
) {
    fun inspect(block: Block): BedRead {
        val structure = BedStructure.discover(block) ?: return BedRead.Unavailable
        val snapshot = snapshot(structure)
        return when {
            snapshot == null -> BedRead.Unavailable
            snapshot.marks.values.all { it == null } -> BedRead.Unmarked
            else -> inspectMarked(structure, snapshot)
        }
    }

    private fun inspectMarked(
        structure: BedStructure,
        snapshot: BlockMarkBatchSnapshot,
    ): BedRead {
        val distinctMarks = snapshot.marks.values.distinct()
        val mark = distinctMarks.singleOrNull() ?: return BedRead.Unavailable
        val unavailable = !snapshot.canWrite || structure.parts.any(pending::contains)
        val validMark = mark.materialKey == Material.WHITE_BED.key.key && mark.revision != null
        return if (!validMark || unavailable || !structure.isComplete()) {
            BedRead.Unavailable
        } else {
            val air = Material.AIR.createBlockData()
            val removed = structure.parts.map { BlockStateRestore(it.state, air) }.toMutableList()
            BedRead.Marked(mark, structure, removed)
        }
    }

    private fun snapshot(structure: BedStructure): BlockMarkBatchSnapshot? {
        val read = batches.readBatch(structure.parts.map(Block::position))
        return (read as? BlockMarkBatchReadResult.Available)?.snapshot
    }

    fun mayAffectUnmarkedBed(block: Block): Boolean {
        val structure = BedStructure.discover(block) ?: return false
        return !structure.parts.any(pending::contains) && snapshot(structure)?.marks?.values?.all { it == null } == true
    }

    fun queue(
        bed: BedRead.Marked,
        finish: () -> Boolean,
    ) = pending.reserve(bed.structure.parts, finish)

    fun finish(
        bed: BedRead.Marked,
        checkedMark: BlockMark,
        removalConfirmed: Boolean,
    ): Boolean {
        val blocks = bed.structure.parts
        val canRestore = bed.remaining.all { it.matches() || it.previous.block.blockData == it.previous.blockData }
        return when {
            !removalConfirmed && canRestore -> restore(bed.remaining, "bed removal was not confirmed")
            cleanup.clear(blocks, checkedMark, retireCounterpart = !removalConfirmed) -> true
            blocks.all { it.type.isAir } -> restore(bed.remaining, "cannot clear bed marks")
            else -> cleanup.defer(blocks, checkedMark, retireCounterpart = !removalConfirmed)
        }
    }
}

internal sealed interface BedRead {
    data object Unmarked : BedRead

    data object Unavailable : BedRead

    data class Marked(
        val mark: BlockMark,
        val structure: BedStructure,
        val remaining: MutableList<BlockStateRestore>,
    ) : BedRead
}
