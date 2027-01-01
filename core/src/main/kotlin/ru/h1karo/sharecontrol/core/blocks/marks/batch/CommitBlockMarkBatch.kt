// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks.batch

import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules

/** Applies world eligibility to each new mark before attempting a conditional batch write. */
class CommitBlockMarkBatch(
    private val batches: BlockMarkBatches,
) {
    /**
     * Policy refusals precede storage. Return the verified storage outcome otherwise.
     * @throws BlockMarkBatchWriteException with storage guarantee and recovery evidence intact.
     */
    @Throws(BlockMarkBatchWriteException::class)
    operator fun invoke(
        snapshot: BlockMarkBatchSnapshot,
        changes: Map<BlockPosition, BlockMarkBatchChange>,
        rules: BlockRules,
    ): BlockMarkBatchWriteResult {
        val requested = changes.toMap()
        if (requested.isEmpty() || requested.keys != snapshot.marks.keys) {
            return BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.INCOMPLETE_OBJECT)
        }

        val addsIneligibleMark =
            requested.any { (position, change) ->
                val mark = change.mark ?: return@any false
                val isNew = mark != snapshot.marks[position]
                isNew && !rules.allowsCreativePlacement(mark.materialKey)
            }

        return if (addsIneligibleMark) {
            BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.INELIGIBLE_MATERIAL)
        } else {
            batches.writeBatch(snapshot, requested)
        }
    }
}
