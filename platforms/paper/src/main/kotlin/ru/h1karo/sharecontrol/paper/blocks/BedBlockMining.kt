// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.Material
import org.bukkit.block.Block
import ru.h1karo.sharecontrol.core.blocks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatchChange
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatchWriteResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatches

internal class BedBlockMining(
    private val batches: BlockMarkBatches,
    private val pending: PendingBlockChanges,
    private val restore: RestoreBlockStates,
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
            BedRead.Marked(mark, structure, snapshot, removed)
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
    ): Boolean = pending.add(bed.structure.parts, finish)

    fun finish(
        bed: BedRead.Marked,
        removalConfirmed: Boolean,
    ): Boolean {
        val blocks = bed.structure.parts
        if (blocks.all { it.type.isAir } && removalConfirmed) {
            val changes =
                blocks.associate { block ->
                    block.position() to BlockMarkBatchChange(block.type.key.key, null)
                }
            return when (val result = batches.writeBatch(bed.snapshot, changes)) {
                BlockMarkBatchWriteResult.Applied, BlockMarkBatchWriteResult.Unchanged -> true
                is BlockMarkBatchWriteResult.Rejected -> restore(bed.remaining, result.reason.name)
            }
        }

        return restore(bed.remaining, "removal of both bed parts could not be confirmed")
    }
}

internal sealed interface BedRead {
    data object Unmarked : BedRead

    data object Unavailable : BedRead

    data class Marked(
        val mark: BlockMark,
        val structure: BedStructure,
        val snapshot: BlockMarkBatchSnapshot,
        val remaining: MutableList<BlockStateRestore>,
    ) : BedRead
}
