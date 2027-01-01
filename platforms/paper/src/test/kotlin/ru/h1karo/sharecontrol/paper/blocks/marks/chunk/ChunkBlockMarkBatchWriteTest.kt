// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.marks.chunk

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchRejection
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteException
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteException.Guarantee
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteResult
import ru.h1karo.sharecontrol.core.context.WorldId
import ru.h1karo.sharecontrol.paper.blocks.marks.chunk.ChunkBlockMarkBatchWrite.Entry
import ru.h1karo.sharecontrol.paper.blocks.marks.chunk.ChunkMarkData.StoredRecord.Available
import ru.h1karo.sharecontrol.paper.testing.TestPersistentData
import java.util.UUID

internal class ChunkBlockMarkBatchWriteTest {
    private val source = BlockPosition(WorldId(UUID(0, 1)), 4, 5, 6)
    private val target = source.copy(x = 5)
    private val sourceKey = NamespacedKey("sharecontrol", "block_mark_4_5_6")
    private val targetKey = NamespacedKey("sharecontrol", "block_mark_5_5_6")
    private val author = BlockAttribution(UUID(0, 2))
    private val legacy = BlockMark("stone", author)
    private val original = BlockMarkCodec.encode(legacy)
    private val revised = legacy.copy(revision = UUID(0, 3))
    private val removal = Entry(sourceKey, Available(legacy, original), null)
    private val insertion = Entry(targetKey, null, revised)
    private val changes = mapOf(source to removal, target to insertion)
    private var data = Store()
    private val batch = ChunkBlockMarkBatchWrite { data.container() }
    private val primary = IllegalStateException("write")
    private val secondary = IllegalArgumentException("compensation")

    @Test
    fun stagingFailureAndStaleBytesMakeNoLiveWrite() {
        data.putBytes(sourceKey, original)
        val invalid = Entry(targetKey, null, revised.copy(materialKey = "bad key"))
        val failure = assertThrows<BlockMarkBatchWriteException> { batch.write(changes + (target to invalid)) }
        assertEquals(Guarantee.UNCHANGED, failure.guarantee)
        assertTrue(failure.cause is IllegalArgumentException)
        data.putBytes(sourceKey, BlockMarkCodec.encode(revised))
        val conflict = BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.CONFLICTING_MARK)
        assertEquals(conflict, batch.write(changes))
        data.putBytes(sourceKey, original)
        data.putBytes(targetKey, BlockMarkCodec.encode(revised))
        assertEquals(conflict, batch.write(changes))
        assertTrue(data.mutations.isEmpty())
    }

    @Test
    fun presentButUnreadableIsNeverAbsenceEvenDuringConfirmation() {
        data.putBytes(sourceKey, original)
        data.unreadable = sourceKey
        val failure = assertThrows<BlockMarkBatchWriteException> { batch.write(changes) }
        assertEquals(Guarantee.UNCHANGED, failure.guarantee)
        assertTrue(data.mutations.isEmpty())

        data.unreadable = null
        data.after = { key ->
            if (key == sourceKey) {
                data.putBytes(key, original)
                data.unreadable = key
            }
        }

        val uncertain = assertThrows<BlockMarkBatchWriteException> { batch.write(changes) }
        assertEquals(Guarantee.UNCONFIRMED, uncertain.guarantee)
        assertTrue(uncertain.suppressed.isNotEmpty())
        assertArrayEquals(original, data.bytes(sourceKey))
        assertFalse(data.has(targetKey))
    }

    @Test
    fun failedRestorationReopensStorageAndChecksEvenUnattemptedSlots() {
        data.putBytes(sourceKey, original)
        data.after = { throw primary }
        data.before = { key ->
            if (key == sourceKey && !data.has(key)) {
                throw secondary
            }
        }
        val failure = assertThrows<BlockMarkBatchWriteException> { batch.write(changes) }
        assertEquals(Guarantee.UNCONFIRMED, failure.guarantee)
        assertSame(primary, failure.cause)
        assertSame(secondary, failure.suppressed.single())
        assertFalse(data.has(sourceKey))
        val detached = data
        data = Store()
        val newer = BlockMarkCodec.encode(revised.copy(revision = UUID(3, 4)))
        data.putBytes(targetKey, newer)
        val recovery = requireNotNull(failure.recovery)
        val conflict = assertThrows<BlockMarkBatchWriteException> { recovery.retry(changes.keys) }
        assertEquals(Guarantee.UNCONFIRMED, conflict.guarantee)
        assertArrayEquals(original, data.bytes(sourceKey))
        assertArrayEquals(newer, data.bytes(targetKey))
        assertFalse(detached.has(sourceKey))

        data.container().remove(sourceKey)
        val empty = assertThrows<BlockMarkBatchWriteException> { recovery.retry(emptySet()) }
        assertEquals(Guarantee.UNCONFIRMED, empty.guarantee)
        assertThrows<BlockMarkBatchWriteException> { recovery.retry(changes.keys) }
        assertFalse(data.has(sourceKey))
    }

    @Test
    fun silentlySkippedRestorationIdentifiesTheUnconfirmedPosition() {
        data.putBytes(sourceKey, original)
        data.after = { throw primary }
        data.skipWrites = true
        val failure = assertThrows<BlockMarkBatchWriteException> { batch.write(changes) }
        assertEquals(Guarantee.UNCONFIRMED, failure.guarantee)
        assertSame(primary, failure.cause)
        val mismatch = failure.suppressed.single()
        val detail = mismatch.message.orEmpty()
        assertTrue(detail.contains(source.toString()))
        assertTrue(primary.suppressed.isEmpty())
        assertFalse(data.has(sourceKey))
    }

    @Test
    fun interruptedReadDoesNotAuthorizeBlindRestorationOverANewerRevision() {
        data.putBytes(sourceKey, original)
        val newer = BlockMarkCodec.encode(revised.copy(revision = UUID(3, 4)))
        data.after = { key ->
            if (key == targetKey) {
                data.putBytes(key, newer)
                data.nextReadFailure = secondary
                throw primary
            }
        }

        val failure = assertThrows<BlockMarkBatchWriteException> { batch.write(changes) }
        assertEquals(Guarantee.UNCONFIRMED, failure.guarantee)
        assertSame(primary, failure.cause)
        assertSame(secondary, failure.suppressed.single())
        assertArrayEquals(original, data.bytes(sourceKey))
        assertArrayEquals(newer, data.bytes(targetKey))
        assertThrows<BlockMarkBatchWriteException> { requireNotNull(failure.recovery).retry(changes.keys) }
        assertArrayEquals(newer, data.bytes(targetKey))
    }

    @Test
    fun noOpAndMixedWritePreserveUnchangedLegacyBytes() {
        data.putBytes(sourceKey, original)
        val keep = Entry(sourceKey, Available(legacy, original), legacy)
        assertEquals(BlockMarkBatchWriteResult.Unchanged, batch.write(mapOf(source to keep)))
        assertEquals(BlockMarkBatchWriteResult.Applied, batch.write(changes + (source to keep)))
        assertEquals(listOf(targetKey), data.mutations)
        assertArrayEquals(original, data.bytes(sourceKey))
        assertArrayEquals(BlockMarkCodec.encode(revised), data.bytes(targetKey))
    }

    private class Store : TestPersistentData() {
        val mutations = mutableListOf<NamespacedKey>()
        var before: (NamespacedKey) -> Unit = {}
        var after: (NamespacedKey) -> Unit = {}
        var skipWrites = false
        var unreadable: NamespacedKey? = null
        var nextReadFailure: RuntimeException? = null

        override fun read(
            key: NamespacedKey,
            type: PersistentDataType<*, *>,
        ): Any? {
            val failure = nextReadFailure
            nextReadFailure = null
            if (failure != null) {
                throw failure
            }

            return if (key == unreadable) null else super.read(key, type)
        }

        override fun write(
            key: NamespacedKey,
            type: PersistentDataType<*, *>,
            value: Any,
        ) {
            before(key)
            mutations += key
            if (skipWrites) {
                return
            }

            super.write(key, type, value)
            after(key)
        }

        override fun remove(key: NamespacedKey) {
            before(key)
            mutations += key
            super.remove(key)
            after(key)
        }
    }
}
