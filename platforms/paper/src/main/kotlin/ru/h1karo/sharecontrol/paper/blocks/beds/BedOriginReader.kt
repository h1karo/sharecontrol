// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds

import org.bukkit.Material
import org.bukkit.block.Block
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.position.position

internal class BedOriginReader(
    private val batches: BlockMarkBatches,
    private val pending: PendingBlockLookup,
) {
    fun inspect(block: Block): Result {
        val structure = BedStructure.find(block) ?: return Result.Unavailable
        val snapshot = readSnapshot(structure)
        return when {
            snapshot == null -> Result.Unavailable
            snapshot.marks.values.all { it == null } -> Result.Unmarked
            else -> inspectMarked(structure, snapshot)
        }
    }

    private fun inspectMarked(
        structure: BedStructure,
        snapshot: BlockMarkBatchSnapshot,
    ): Result {
        val distinctMarks = snapshot.marks.values.distinct()
        val mark = distinctMarks.singleOrNull() ?: return Result.Unavailable
        val unavailable = !snapshot.canWrite || structure.parts.any { pending.contains(it.position()) }
        val validMark = mark.materialKey == Material.WHITE_BED.key.key && mark.revision != null
        return if (!validMark || unavailable || !structure.isComplete()) {
            Result.Unavailable
        } else {
            Result.Marked(mark, structure)
        }
    }

    private fun readSnapshot(structure: BedStructure): BlockMarkBatchSnapshot? {
        val read = batches.readBatch(structure.parts.map(Block::position))
        return (read as? BlockMarkBatchReadResult.Available)?.snapshot
    }

    fun evaluateUnmarkedAccess(block: Block): Access {
        val structure = BedStructure.find(block) ?: return Access.DENIED
        val occupied = structure.parts.any { pending.contains(it.position()) }
        val snapshot = if (occupied) null else readSnapshot(structure)
        return if (snapshot?.marks?.values?.all { it == null } == true) Access.ALLOWED else Access.DENIED
    }

    enum class Access {
        ALLOWED,
        DENIED,
    }

    sealed interface Result {
        data object Unmarked : Result

        data object Unavailable : Result

        data class Marked(
            val mark: BlockMark,
            val structure: BedStructure,
        ) : Result
    }
}
