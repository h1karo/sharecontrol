// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks.batch

import ru.h1karo.sharecontrol.core.blocks.BlockPosition

/**
 * Takes and conditionally updates complete mark snapshots on the server thread. Implementations
 * verify every final material and prior record before changing any mark. A rejected write leaves
 * every prior record intact. Callers must discover and validate all affected world positions.
 */
interface BlockMarkBatches {
    sealed interface BlockMarkBatchReadResult {
        data class Available(
            val snapshot: BlockMarkBatchSnapshot,
        ) : BlockMarkBatchReadResult

        data class Rejected(
            val reason: BlockMarkBatchRejection,
        ) : BlockMarkBatchReadResult
    }

    fun readBatch(positions: List<BlockPosition>): BlockMarkBatchReadResult

    /**
     * Rejected means no mutation. Unchanged verifies the complete request without writing.
     * Applied confirms all requested records in memory, without promising a disk flush.
     * @throws BlockMarkBatchWriteException on storage failure, including unconfirmed compensation.
     */
    @Throws(BlockMarkBatchWriteException::class)
    fun writeBatch(
        snapshot: BlockMarkBatchSnapshot,
        changes: Map<BlockPosition, BlockMarkBatchChange>,
    ): BlockMarkBatchWriteResult
}
