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
import java.util.logging.Logger

internal class BedBlockMining(
    private val batches: BlockMarkBatches,
    private val pending: PendingBlockChanges,
    private val restore: RestoreBlockStates,
    private val logger: Logger,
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
    ): Boolean = pending.add(bed.structure.parts, finish)

    fun finish(
        bed: BedRead.Marked,
        removalConfirmed: Boolean,
    ): Boolean {
        if (!removalConfirmed) {
            return restore(bed.remaining, "removal of both bed parts could not be confirmed")
        }

        return clearRemovedBed(bed)
    }

    private fun clearRemovedBed(bed: BedRead.Marked): Boolean {
        val blocks = bed.structure.parts
        val current = snapshot(bed.structure) ?: return recover(bed, "unavailable marks")
        // A refill may already have its own revision. Clear only the dismantled pair's records.
        val changes =
            blocks.associate { block ->
                val position = block.position()
                val replacement = current.marks[position]?.takeUnless { it == bed.mark }
                position to BlockMarkBatchChange(block.type.key.key, replacement)
            }
        return when (val result = batches.writeBatch(current, changes)) {
            BlockMarkBatchWriteResult.Applied, BlockMarkBatchWriteResult.Unchanged -> true
            is BlockMarkBatchWriteResult.Rejected -> recover(bed, result.reason.name)
        }
    }

    private fun recover(
        bed: BedRead.Marked,
        reason: String,
    ): Boolean {
        if (bed.structure.parts.all { it.type.isAir } && bed.cleanupFailures == 0) {
            return restore(bed.remaining, reason)
        }

        // A refill rules out world rollback, even if the replacement disappears during retry.
        bed.cleanupFailures++
        val exhausted = bed.cleanupFailures > CLEAR_RETRIES
        if (exhausted) {
            val positions = bed.structure.parts.map(Block::position)
            logger.severe("Cannot clear bed revision ${bed.mark.revision} at $positions after retries ($reason).")
        }
        return exhausted
    }

    private companion object {
        const val CLEAR_RETRIES = 3
    }
}

internal sealed interface BedRead {
    data object Unmarked : BedRead

    data object Unavailable : BedRead

    data class Marked(
        val mark: BlockMark,
        val structure: BedStructure,
        val remaining: MutableList<BlockStateRestore>,
        var cleanupFailures: Int = 0,
    ) : BedRead
}
