// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchChange
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchRejection
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchWriteResult
import ru.h1karo.sharecontrol.core.context.WorldId
import ru.h1karo.sharecontrol.paper.blocks.position.chunkPosition
import java.util.UUID

internal class MovementIntentTest {
    private val source = BlockPosition(WorldId(UUID(0, 1)), x = -2, y = 10, z = 2)
    private val target = source.copy(x = -1)
    private val mark = BlockMark("stone", BlockAttribution(UUID(0, 2)), UUID(0, 3))
    private val stone = MovementState("minecraft:stone", mark)
    private val empty = MovementState("minecraft:air", null)
    private val head = MovementState("minecraft:piston_head[facing=east,short=false,type=normal]", null)
    private val intent = MovementIntent(mapOf(source to stone, target to empty), mapOf(source to head, target to stone))
    private val final = mapOf(source to head.data, target to stone.data)
    private val original = mapOf(source to mark, target to null)
    private val batches = MemoryBatch(original)

    @Test
    fun retryInterruptedWriteThenReplayAfterCommitBeforeRetirement() {
        batches.fail = true
        assertFalse(intent.settle(batches, final))
        assertEquals(original, batches.records)

        batches.fail = false
        assertTrue(intent.settle(batches, final))
        assertEquals(mapOf(source to null, target to mark), batches.records)

        assertTrue(intent.settle(batches, final))
        assertEquals(2, batches.attempts)
    }

    @Test
    fun cancellationPartialWorldAndConflictingRevisionNeverWrite() {
        assertTrue(intent.settle(batches, mapOf(source to stone.data, target to empty.data)))
        assertFalse(intent.settle(batches, final + (source to head.data.replace("east", "west"))))
        assertFalse(intent.settle(batches, final + (target to empty.data)))
        batches.records = original + (source to mark.copy(revision = UUID(0, 4)))
        assertFalse(intent.settle(batches, final))
        assertEquals(0, batches.attempts)
    }

    @Test
    fun aShortPulseRequiresTheWholeActuatorToRetractAndEveryPayloadToArrive() {
        val base = source.copy(x = -3)
        val closed = MovementState("minecraft:piston[extended=false,facing=east]", null)
        val open = MovementState("minecraft:piston[extended=true,facing=east]", null)
        val push = MovementIntent(intent.before + (base to closed), intent.after + (base to open))
        val returned = mapOf(base to closed.data, source to empty.data, target to stone.data)
        batches.records = original + (base to null)

        assertFalse(push.settle(batches, returned + (base to open.data)))
        assertFalse(push.settle(batches, returned + (target to empty.data)))
        assertEquals(0, batches.attempts)
        assertTrue(push.settle(batches, returned))
        assertEquals(mapOf(base to null, source to null, target to mark), batches.records)
    }

    @Test
    fun journalRejectsChangedBytesUnknownVersionAndWrongChunk() {
        val chunk = chunkPosition(source)
        val heights = -64..319
        val bytes = MovementCodec.encode(intent)
        assertEquals(intent, MovementCodec.decode(bytes, chunk, heights))
        assertNull(MovementCodec.decode(bytes, chunk.copy(z = 1), heights))
        assertNull(MovementCodec.decode(bytes, chunk, -64..0))
        assertNull(MovementCodec.decode(bytes.copyOf(bytes.size - 1), chunk, heights))
        assertNull(MovementCodec.decode(bytes + 0.toByte(), chunk, heights))
        bytes[3] = 2
        assertNull(MovementCodec.decode(bytes, chunk, heights))
        bytes[3] = 1
        bytes[bytes.lastIndex] = bytes.last().inc()
        assertNull(MovementCodec.decode(bytes, chunk, heights))
    }

    private class MemoryBatch(
        var records: Map<BlockPosition, BlockMark?>,
    ) : BlockMarkBatches {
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
                return BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.UNAVAILABLE)
            }

            records = changes.mapValues { it.value.mark }
            return BlockMarkBatchWriteResult.Applied
        }
    }
}
