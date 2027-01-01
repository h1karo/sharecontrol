// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.movement.journal

import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchChange
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchRejection
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteException
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteResult
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchReadResult

internal class SettleBlockMovement(
    private val batches: BlockMarkBatches,
) {
    enum class Outcome {
        SETTLED,
        PENDING,
    }

    class WriteRejected(
        val reason: BlockMarkBatchRejection,
    ) : RuntimeException("Movement batch rejected: $reason")

    /**
     * PENDING leaves an ambiguous world or unreadable snapshot for a later tick.
     * Cancellation and replay of an applied batch both settle without writing.
     * @throws BlockMarkBatchWriteException if storage cannot confirm the transfer. Keep the intent.
     * @throws WriteRejected if a required conditional mark transfer was refused.
     */
    @Throws(WriteRejected::class, BlockMarkBatchWriteException::class)
    fun reconcile(
        intent: MovementIntent,
        live: Map<BlockPosition, String>,
    ): Outcome {
        val before = intent.before
        val read = batches.readBatch(before.keys.toList()) as? BlockMarkBatchReadResult.Available
        val current = read?.snapshot ?: return Outcome.PENDING
        val original = before.mapValues { it.value.mark }
        return when {
            !current.canWrite -> {
                Outcome.PENDING
            }

            live == before.mapValues { it.value.data } -> {
                if (current.marks == original) Outcome.SETTLED else Outcome.PENDING
            }

            !intent.matchesResult(live) -> {
                Outcome.PENDING
            }

            current.marks == intent.after.mapValues { it.value.mark } -> {
                Outcome.SETTLED
            }

            current.marks != original -> {
                Outcome.PENDING
            }

            else -> {
                commit(intent, current, live)
                Outcome.SETTLED
            }
        }
    }

    private fun commit(
        intent: MovementIntent,
        current: BlockMarkBatchSnapshot,
        live: Map<BlockPosition, String>,
    ) {
        val changes =
            intent.after.mapValues { (position, state) ->
                val data = live.getValue(position)
                val key = data.substringBefore('[').removePrefix("minecraft:")
                BlockMarkBatchChange(key, state.mark)
            }
        when (val result = batches.writeBatch(current, changes)) {
            BlockMarkBatchWriteResult.Applied, BlockMarkBatchWriteResult.Unchanged -> Unit
            is BlockMarkBatchWriteResult.Rejected -> throw WriteRejected(result.reason)
        }
    }
}
