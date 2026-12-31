// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks.batch

import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition

/**
 * Takes and conditionally updates complete mark snapshots on the server thread. Implementations
 * verify every final material and prior record before changing any mark. A rejected write leaves
 * every prior record intact. Callers must discover and validate all affected world positions.
 */
interface BlockMarkBatches {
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

    fun readBatch(positions: List<BlockPosition>): BlockMarkBatchReadResult

    fun writeBatch(
        snapshot: BlockMarkBatchSnapshot,
        changes: Map<BlockPosition, BlockMarkBatchChange>,
    ): BlockMarkBatchWriteResult
}
