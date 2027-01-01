// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.movement.journal

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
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
import ru.h1karo.sharecontrol.paper.blocks.position.chunkPosition
import java.nio.ByteBuffer
import java.util.HexFormat
import java.util.UUID
import java.util.zip.CRC32

internal class MovementIntentTest {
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

    @Test
    fun constructionAndCopyKeepOrderedSnapshotsAndActuatorIdentity() {
        val base = source.copy(x = -3)
        val closed = MovementIntent.State("minecraft:piston[extended=false,facing=east]", null)
        val open = MovementIntent.State("minecraft:piston[extended=true,facing=east]", null)
        val before = (intent.before + (base to closed)).toMutableMap()
        val after = (intent.after + (base to open)).toMutableMap()
        val push = MovementIntent(before = before, after = after)
        val copy = intent.copy(before = before, after = after)
        val encoded = MovementCodec.encode(push)
        before.clear()
        after[source] = empty
        after.remove(base)

        for (snapshot in listOf(push, copy)) {
            assertEquals(listOf(source, target, base), snapshot.before.keys.toList())
            assertEquals(listOf(source, target, base), snapshot.after.keys.toList())
            assertTrue(snapshot.extends(base = base, head = source))
            assertEquals(push, snapshot)
            assertEquals(push.hashCode(), snapshot.hashCode())
            assertArrayEquals(encoded, MovementCodec.encode(snapshot.copy()))
            assertThrows<UnsupportedOperationException> { (snapshot.before as MutableMap<*, *>).clear() }
            assertThrows<UnsupportedOperationException> { (snapshot.after as MutableMap<*, *>).clear() }
        }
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

    // Independent v1 record with a negative source X and a revision-bearing mark on both sides.
    @Test
    fun recoverV1AndRejectInvalidGeometryEvenWithAValidChecksum() {
        val hex =
            "000000010000000000000000000000000000000100000002fffffffe0000000a00000002000f6d69" +
                "6e6563726166743a73746f6e65002f5343424d00000002000573746f6e6500000000000000000000" +
                "00000000000200000000000000000000000000000003003a6d696e6563726166743a706973746f6e" +
                "5f686561645b666163696e673d656173742c73686f72743d66616c73652c747970653d6e6f726d61" +
                "6c5d0000ffffffff0000000a00000002000d6d696e6563726166743a6169720000000f6d696e6563" +
                "726166743a73746f6e65002f5343424d00000002000573746f6e6500000000000000000000000000" +
                "0000020000000000000000000000000000000300000000c9996b01"
        val bytes = HexFormat.of().parseHex(hex)
        val chunk = chunkPosition(source)
        assertEquals(intent, MovementCodec.decode(bytes, chunk, -64..319))
        assertArrayEquals(bytes, MovementCodec.encode(intent))

        // Version, empty and oversized counts, duplicate source and destination.
        for ((offset, value) in listOf(0 to 2, 20 to 0, 20 to 65, 164 to -2)) {
            val invalid = bytes.copyOf()
            val buffer = ByteBuffer.wrap(invalid)
            buffer.putInt(offset, value)
            val end = invalid.size - Long.SIZE_BYTES
            val checksum = CRC32()
            checksum.update(invalid, 0, end)
            buffer.putLong(end, checksum.value)
            assertNull(MovementCodec.decode(invalid, chunk, -64..319))
        }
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
