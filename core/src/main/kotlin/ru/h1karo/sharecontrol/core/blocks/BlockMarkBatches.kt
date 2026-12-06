// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks

import java.util.Collections

/** Every requested position has an entry. A null record represents a known empty mark. */
class BlockMarkBatchSnapshot(
    marks: Map<BlockPosition, BlockMark?>,
    /** Whether the snapshot's storage boundary supports a write covering all positions. */
    val canWrite: Boolean,
) {
    val marks: Map<BlockPosition, BlockMark?> = Collections.unmodifiableMap(marks.toMap())
}

data class BlockMarkBatchChange(
    val expectedMaterialKey: String,
    val mark: BlockMark?,
)

enum class BlockMarkBatchRejection {
    INCOMPLETE_OBJECT,
    DUPLICATE_POSITION,
    MATERIAL_CHANGED,
    UNAVAILABLE,
    CONFLICTING_MARK,
    INELIGIBLE_MATERIAL,
    CROSS_CHUNK_WRITE,
}

sealed interface BlockMarkBatchReadResult {
    data class Available(
        val snapshot: BlockMarkBatchSnapshot,
    ) : BlockMarkBatchReadResult

    data class Rejected(
        val reason: BlockMarkBatchRejection,
    ) : BlockMarkBatchReadResult
}

sealed interface BlockMarkBatchWriteResult {
    data object Applied : BlockMarkBatchWriteResult

    data object Unchanged : BlockMarkBatchWriteResult

    data class Rejected(
        val reason: BlockMarkBatchRejection,
    ) : BlockMarkBatchWriteResult
}

/**
 * Takes and conditionally updates complete mark snapshots on the server thread. Implementations
 * verify every final material and prior record before changing any mark. A rejected write leaves
 * every prior record intact. Callers must discover and validate all affected world positions.
 */
interface BlockMarkBatches {
    fun readBatch(positions: List<BlockPosition>): BlockMarkBatchReadResult

    fun writeBatch(
        snapshot: BlockMarkBatchSnapshot,
        changes: Map<BlockPosition, BlockMarkBatchChange>,
    ): BlockMarkBatchWriteResult
}

/** Applies world eligibility to each new mark before attempting a conditional batch write. */
class CommitBlockMarkBatch(
    private val batches: BlockMarkBatches,
) {
    operator fun invoke(
        snapshot: BlockMarkBatchSnapshot,
        changes: Map<BlockPosition, BlockMarkBatchChange>,
        rules: BlockRules,
    ): BlockMarkBatchWriteResult {
        if (changes.isEmpty() || changes.keys != snapshot.marks.keys) {
            return BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.INCOMPLETE_OBJECT)
        }

        val addsIneligibleMark =
            changes.any { (position, change) ->
                val mark = change.mark ?: return@any false
                val isNew = mark != snapshot.marks[position]
                isNew && rules.evaluateCreativeMaterial(mark.materialKey) != CreativeMaterialEligibility.Allowed
            }

        return if (addsIneligibleMark) {
            BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.INELIGIBLE_MATERIAL)
        } else {
            batches.writeBatch(snapshot, changes)
        }
    }
}
