// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.movement.journal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchChange
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchRejection
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteException
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteResult
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.core.context.WorldId
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.SettleBlockMovement.Outcome
import java.util.UUID

internal class SettleBlockMovementTest {
    private val source = BlockPosition(WorldId(UUID(0, 1)), x = -2, y = 10, z = 2)
    private val target = source.copy(x = -1)
    private val mark = BlockMark("stone", BlockAttribution(UUID(0, 2)), UUID(0, 3))
    private val stone = MovementIntent.State("minecraft:stone", mark)
    private val empty = MovementIntent.State("minecraft:air", null)
    private val head = MovementIntent.State("minecraft:piston_head[facing=east,short=false,type=normal]", null)
    private val intent =
        MovementIntent(
            before = mapOf(source to stone, target to empty),
            after = mapOf(source to head, target to stone),
        )
    private val final = mapOf(source to head.data, target to stone.data)
    private val original = mapOf(source to mark, target to null)
    private val batches = MemoryBatch(original)
    private val settlement = SettleBlockMovement(batches)

    @Test
    fun retryInterruptedWriteThenReplayAfterCommitBeforeRetirement() {
        batches.fail = true
        repeat(2) {
            val failure = assertThrows<SettleBlockMovement.WriteRejected> { settlement.reconcile(intent, final) }
            assertEquals(BlockMarkBatchRejection.CONFLICTING_MARK, failure.reason)
            assertEquals(original, batches.records)
        }

        batches.fail = false
        assertEquals(Outcome.SETTLED, settlement.reconcile(intent, final))
        assertEquals(mapOf(source to null, target to mark), batches.records)

        assertEquals(Outcome.SETTLED, settlement.reconcile(intent, final))
        assertEquals(3, batches.attempts)
    }

    @Test
    fun partialWriteNeedsCompleteEvidenceBeforeRetryOrRetirement() {
        batches.interrupt = true
        val failure = assertThrows<BlockMarkBatchWriteException> { settlement.reconcile(intent, final) }
        assertEquals(BlockMarkBatchWriteException.Guarantee.UNCONFIRMED, failure.guarantee)
        assertEquals(Outcome.PENDING, settlement.reconcile(intent, final))
        assertEquals(Outcome.PENDING, settlement.reconcile(intent, mapOf(source to stone.data, target to empty.data)))
        assertEquals(1, batches.attempts)

        batches.records = mapOf(source to null, target to mark)
        assertEquals(Outcome.SETTLED, settlement.reconcile(intent, final))
        assertEquals(1, batches.attempts)
    }

    @Test
    fun cancellationPartialWorldAndConflictingRevisionNeverWrite() {
        assertEquals(Outcome.SETTLED, settlement.reconcile(intent, mapOf(source to stone.data, target to empty.data)))
        val reversed = final + (source to head.data.replace("east", "west"))
        assertEquals(Outcome.PENDING, settlement.reconcile(intent, reversed))
        assertEquals(Outcome.PENDING, settlement.reconcile(intent, final + (target to empty.data)))
        batches.records = original + (source to mark.copy(revision = UUID(0, 4)))
        assertEquals(Outcome.PENDING, settlement.reconcile(intent, final))
        assertEquals(0, batches.attempts)
    }

    @Test
    fun aShortPulseRequiresTheWholeActuatorToRetractAndEveryPayloadToArrive() {
        val base = source.copy(x = -3)
        val closed = MovementIntent.State("minecraft:piston[extended=false,facing=east]", null)
        val open = MovementIntent.State("minecraft:piston[extended=true,facing=east]", null)
        val push = MovementIntent(before = intent.before + (base to closed), after = intent.after + (base to open))
        val returned = mapOf(base to closed.data, source to empty.data, target to stone.data)
        batches.records = original + (base to null)

        assertEquals(Outcome.PENDING, settlement.reconcile(push, returned + (base to open.data)))
        assertEquals(Outcome.PENDING, settlement.reconcile(push, returned + (target to empty.data)))
        assertEquals(0, batches.attempts)
        assertEquals(Outcome.SETTLED, settlement.reconcile(push, returned))
        assertEquals(mapOf(base to null, source to null, target to mark), batches.records)
    }

    private class MemoryBatch(
        var records: Map<BlockPosition, BlockMark?>,
    ) : BlockMarkBatches {
        var interrupt = false
        var fail = false
        var attempts = 0

        override fun readBatch(positions: List<BlockPosition>): BlockMarkBatchReadResult =
            BlockMarkBatchReadResult.Available(BlockMarkBatchSnapshot(records.filterKeys { it in positions }, true))

        override fun writeBatch(
            snapshot: BlockMarkBatchSnapshot,
            changes: Map<BlockPosition, BlockMarkBatchChange>,
        ): BlockMarkBatchWriteResult {
            attempts++
            assertEquals(records, snapshot.marks)

            if (fail) {
                return BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.CONFLICTING_MARK)
            }

            if (interrupt) {
                records = records + (changes.keys.first() to null)
                val cause = IllegalStateException("interrupted transfer")
                throw BlockMarkBatchWriteException(BlockMarkBatchWriteException.Guarantee.UNCONFIRMED, cause)
            }

            records = changes.mapValues { it.value.mark }
            return BlockMarkBatchWriteResult.Applied
        }
    }
}
