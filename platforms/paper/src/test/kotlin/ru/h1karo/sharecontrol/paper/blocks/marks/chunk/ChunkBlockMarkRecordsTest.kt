// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.marks.chunk

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkConflictException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEdit
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEditResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkUnavailableException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.paper.blocks.marks.chunk.ChunkBlockMarkRecords.LiveBlockShape
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.UUID

internal class ChunkBlockMarkRecordsTest {
    @Test
    fun readsSetsAndConditionallyClearsTheStoredMark() {
        val fixture = RecordFixture()

        assertEquals(BlockMarkReadResult.Unmarked, fixture.records.read(fixture.container, fixture.key, "stone"))
        fixture.setMark()
        val storedMark = fixture.readMark()
        assertEquals(mark, storedMark.copy(revision = null))
        assertNotNull(storedMark.revision)
        assertEquals(
            BlockMarkEditResult.Unchanged,
            fixture.edit("stone", storedMark, BlockMarkEdit.Mark(newAttribution)),
        )
        assertEquals(storedMark, fixture.readMark())
        assertChanged { fixture.place("dirt", null) }
        assertChanged { fixture.clear(storedMark.copy(materialKey = "dirt")) }
        assertChanged { fixture.clear(storedMark.copy(attribution = newAttribution)) }
        fixture.clear(storedMark)
        assertEquals(BlockMarkReadResult.Unmarked, fixture.records.read(fixture.container, fixture.key, "stone"))
        assertFalse(fixture.data.has(fixture.key))
        assertChanged { fixture.clear(storedMark) }
        assertEquals(BlockMarkEditResult.Unchanged, fixture.edit("stone", null, BlockMarkEdit.Clear))
    }

    @Test
    fun distinguishesAStoredMarkWhoseMaterialDiffersFromTheObservedBlock() {
        val fixture = RecordFixture()
        fixture.setMark()
        val originalBytes = fixture.data.bytes(fixture.key)
        val storedMark = fixture.readMark()

        assertEquals(
            BlockMarkReadResult.MaterialMismatch(storedMark),
            fixture.records.read(fixture.container, fixture.key, "dirt"),
        )

        assertTrue(originalBytes.contentEquals(fixture.data.bytes(fixture.key)))
    }

    @Test
    fun leavesAnUnknownVersionRecordUntouched() {
        val fixture = RecordFixture()
        val unknownVersion = BlockMarkCodec.encode(mark).also { it[7] = 3 }
        fixture.data.putBytes(fixture.key, unknownVersion)

        assertUnavailableRecord(fixture)
        assertTrue(unknownVersion.contentEquals(fixture.data.bytes(fixture.key)))
    }

    @Test
    fun leavesMalformedAndWrongTypeRecordsUntouched() {
        val malformedFixture = RecordFixture()
        val malformed = byteArrayOf(0x53, 0x43, 0x01)
        malformedFixture.data.putBytes(malformedFixture.key, malformed)

        assertUnavailableRecord(malformedFixture)
        assertTrue(malformed.contentEquals(malformedFixture.data.bytes(malformedFixture.key)))

        val wrongTypeFixture = RecordFixture()
        wrongTypeFixture.data.putString(wrongTypeFixture.key, "preserve this value")

        assertUnavailableRecord(wrongTypeFixture)
        assertEquals("preserve this value", wrongTypeFixture.data.string(wrongTypeFixture.key))
    }

    @Test
    fun rollsBackASetThatThrowsBeforeOrAfterMutation() {
        for (failureMoment in listOf(MutationFailure.BEFORE_MUTATION, MutationFailure.AFTER_MUTATION)) {
            val fixture = RecordFixture()
            fixture.data.nextSetFailure = failureMoment

            assertThrows<BlockMarkUnavailableException> { fixture.setMark() }

            assertFalse(fixture.data.has(fixture.key), "record after set failure $failureMoment")
        }
    }

    @Test
    fun recordsAnAcceptedCreativePlacementOverALegacyMark() {
        val fixture = RecordFixture()
        fixture.data.putBytes(fixture.key, BlockMarkCodec.encode(mark))

        fixture.place("stone", mark)

        val replacement = fixture.readMark()
        assertEquals(newAttribution, replacement.attribution)
        assertNotNull(replacement.revision)
        assertChanged { fixture.clear(mark) }
        assertEquals(replacement, fixture.readMark())
    }

    @Test
    fun acceptsReplacementMaterialAndPreservesANewerSameMaterialMark() {
        val fixture = RecordFixture()
        fixture.setMark()
        val old = fixture.readMark()

        fixture.place("glass", old)
        val firstGlass = fixture.readMark("glass")
        fixture.place("glass", firstGlass)

        val secondGlass = fixture.readMark("glass")
        assertEquals(firstGlass.copy(revision = secondGlass.revision), secondGlass)
        assertNotEquals(firstGlass.revision, secondGlass.revision)
        assertChanged { fixture.place("stone", firstGlass) }
        assertChanged { fixture.clear(firstGlass) }
        assertEquals(secondGlass, fixture.readMark("glass"))
        fixture.clear(secondGlass)
    }

    @Test
    fun restoresTheExactPriorRecordWhenReplacementWritesAndThrows() {
        val fixture = RecordFixture()
        val originalBytes = BlockMarkCodec.encode(mark)
        fixture.data.putBytes(fixture.key, originalBytes)
        fixture.data.nextSetFailure = MutationFailure.AFTER_MUTATION

        assertThrows<BlockMarkUnavailableException> { fixture.place("glass", mark) }

        assertTrue(originalBytes.contentEquals(fixture.data.bytes(fixture.key)))
        assertEquals(mark, fixture.readMark())
    }

    @Test
    fun conditionalMarkRepairsAReadableStaleRecordAndPreservesItOnRepeat() {
        val fixture = RecordFixture()
        fixture.data.putBytes(fixture.key, BlockMarkCodec.encode(mark))
        val edit = BlockMarkEdit.Mark(newAttribution)

        val result = fixture.edit("glass", mark, edit)
        val replacement = fixture.readMark("glass")
        val replacementBytes = fixture.data.bytes(fixture.key)
        assertEquals(BlockMarkEditResult.Changed(mark, replacement), result)
        assertEquals(BlockMark("glass", newAttribution), replacement.copy(revision = null))
        assertNotNull(replacement.revision)
        assertEquals(BlockMarkEditResult.Unchanged, fixture.edit("glass", replacement, BlockMarkEdit.Mark(attribution)))
        assertTrue(replacementBytes.contentEquals(fixture.data.bytes(fixture.key)))
    }

    @Test
    fun conditionalEditsCompareTheRevisionBeforeNoOpOrRemoval() {
        val fixture = RecordFixture()
        fixture.setMark()
        val current = fixture.readMark()
        val old = current.copy(revision = null)
        val priorBytes = fixture.data.bytes(fixture.key)

        assertChanged { fixture.edit("stone", old, BlockMarkEdit.Mark(newAttribution)) }
        assertChanged { fixture.edit("glass", old, BlockMarkEdit.Clear) }
        assertTrue(priorBytes.contentEquals(fixture.data.bytes(fixture.key)))

        assertEquals(BlockMarkEditResult.Changed(current, null), fixture.edit("glass", current, BlockMarkEdit.Clear))
        assertEquals(BlockMarkEditResult.Unchanged, fixture.edit("glass", null, BlockMarkEdit.Clear))
        assertFalse(fixture.data.has(fixture.key))
    }

    @Test
    fun refusesConditionalEditsToEitherPartOfAMultipartRecord() {
        val fixture = RecordFixture()
        val bed = mark.copy(materialKey = "white_bed")
        val encoded = BlockMarkCodec.encode(bed)
        fixture.data.putBytes(fixture.key, encoded)

        assertEquals(BlockMarkEditResult.MultiPosition, fixture.edit("white_bed", bed, BlockMarkEdit.Clear))
        assertEquals(BlockMarkEditResult.MultiPosition, fixture.edit("stone", bed, BlockMarkEdit.Clear))
        assertEquals(
            BlockMarkEditResult.MultiPosition,
            fixture.edit("stone", bed, BlockMarkEdit.Mark(newAttribution)),
        )
        assertTrue(encoded.contentEquals(fixture.data.bytes(fixture.key)))

        val singleFixture = RecordFixture()
        singleFixture.setMark()
        val single = singleFixture.readMark()
        assertEquals(BlockMarkEditResult.MultiPosition, singleFixture.edit("white_bed", single, BlockMarkEdit.Clear))
        assertEquals(single, singleFixture.readMark())
    }

    @Test
    fun clearsAStaleMarkUnderOnlyAnUnpairedChest() {
        val fixture = RecordFixture()
        fixture.setMark()
        val stale = fixture.readMark()
        val bytes = fixture.data.bytes(fixture.key)

        val blocked = fixture.edit("chest", stale, BlockMarkEdit.Clear, liveMultipart = true)
        assertEquals(BlockMarkEditResult.MultiPosition, blocked)
        assertTrue(bytes.contentEquals(fixture.data.bytes(fixture.key)))

        assertEquals(
            BlockMarkEditResult.Changed(stale, null),
            fixture.edit("chest", stale, BlockMarkEdit.Clear, liveMultipart = false),
        )
        assertFalse(fixture.data.has(fixture.key))
    }

    @Test
    fun restoresTheExactPriorRecordWhenAdministrativeEditsThrowAfterMutation() {
        val fixture = RecordFixture()
        val priorBytes = BlockMarkCodec.encode(mark)
        fixture.data.putBytes(fixture.key, priorBytes)
        fixture.data.nextSetFailure = MutationFailure.AFTER_MUTATION

        assertThrows<BlockMarkUnavailableException> { fixture.edit("glass", mark, BlockMarkEdit.Mark(newAttribution)) }
        assertTrue(priorBytes.contentEquals(fixture.data.bytes(fixture.key)))

        fixture.data.nextRemoveFailure = MutationFailure.AFTER_MUTATION
        assertThrows<BlockMarkUnavailableException> { fixture.edit("glass", mark, BlockMarkEdit.Clear) }
        assertTrue(priorBytes.contentEquals(fixture.data.bytes(fixture.key)))
    }

    @Test
    fun preservesTheOriginalRecordWhenRemoveThrowsBeforeOrAfterMutation() {
        for (failureMoment in listOf(MutationFailure.BEFORE_MUTATION, MutationFailure.AFTER_MUTATION)) {
            val fixture = RecordFixture()
            fixture.setMark()
            val originalBytes = fixture.data.bytes(fixture.key)
            val storedMark = fixture.readMark()
            fixture.data.nextRemoveFailure = failureMoment

            assertThrows<BlockMarkUnavailableException> { fixture.clear(storedMark) }

            assertTrue(originalBytes.contentEquals(fixture.data.bytes(fixture.key)))
            assertEquals(
                BlockMarkReadResult.Marked(storedMark),
                fixture.records.read(fixture.container, fixture.key, "stone"),
            )
        }
    }

    private fun assertUnavailableRecord(fixture: RecordFixture) {
        assertEquals(BlockMarkReadResult.Unavailable, fixture.records.read(fixture.container, fixture.key, "stone"))
        assertThrows<BlockMarkUnavailableException> { fixture.setMark() }
        assertThrows<BlockMarkUnavailableException> { fixture.clear(mark) }
        assertThrows<BlockMarkUnavailableException> { fixture.place("stone", null) }
        assertThrows<BlockMarkUnavailableException> { fixture.edit("stone", null, BlockMarkEdit.Mark(attribution)) }
        assertThrows<BlockMarkUnavailableException> { fixture.edit("stone", null, BlockMarkEdit.Clear) }
    }

    @Test
    fun failedRecoveryPreservesBothTheWriteAndRollbackCauses() {
        val fixture = RecordFixture()
        fixture.data.nextSetFailure = MutationFailure.AFTER_MUTATION
        fixture.data.nextRemoveFailure = MutationFailure.AFTER_MUTATION

        val failure = assertThrows<BlockMarkUnavailableException> { fixture.setMark() }
        val cause = checkNotNull(failure.cause)
        assertEquals("Injected setter failure after mutation", cause.message)
        assertEquals("Injected remover failure after mutation", failure.suppressed.single().message)
        assertFalse(fixture.data.has(fixture.key))
    }

    @Test
    fun repeatedProviderFailureKeepsTheOriginalCauseDuringSetAndRemovalRecovery() {
        val fixture = RecordFixture()
        val failure = IllegalStateException("Provider unavailable")
        fixture.data.repeatedFailure = failure

        val write = assertThrows<BlockMarkUnavailableException> { fixture.setMark() }
        assertSame(failure, write.cause)
        assertSame(failure, write.suppressed.single())
        assertFalse(fixture.data.has(fixture.key))

        fixture.data.putBytes(fixture.key, BlockMarkCodec.encode(mark))
        val remove = assertThrows<BlockMarkUnavailableException> { fixture.clear(mark) }
        assertSame(failure, remove.cause)
        assertSame(failure, remove.suppressed.single())
        assertTrue(failure.suppressed.isEmpty())
        assertEquals(mark, fixture.readMark())
    }

    @Test
    fun onlyTheAttemptWithAFailedRollbackCarriesRecoveryEvidence() {
        val fixture = RecordFixture()
        val primary = IllegalStateException("write")
        fixture.data.setFailure = primary
        fixture.data.nextRemoveFailure = MutationFailure.AFTER_MUTATION

        val first = assertThrows<BlockMarkUnavailableException> { fixture.setMark() }
        assertFalse(fixture.data.has(fixture.key))
        val next = assertThrows<BlockMarkUnavailableException> { fixture.setMark() }
        assertFalse(fixture.data.has(fixture.key))
        assertSame(primary, first.cause)
        assertSame(primary, next.cause)
        assertEquals("Injected remover failure after mutation", first.suppressed.single().message)
        assertTrue(next.suppressed.isEmpty())
        assertTrue(primary.suppressed.isEmpty())
    }

    private fun assertChanged(action: () -> Unit) {
        val failure = assertThrows<BlockMarkConflictException> { action() }
        assertEquals(BlockMarkConflictException.Reason.MARK_CHANGED, failure.reason)
    }

    private class RecordFixture {
        val key = NamespacedKey("sharecontrol", "block_mark_-17_-64_33")
        val data = FakePersistentData()
        val container = data.container
        val records = ChunkBlockMarkRecords { it == "white_bed" }

        fun readMark(material: String = "stone"): BlockMark {
            val result = records.read(container, key, material) as BlockMarkReadResult.Marked
            return result.mark
        }

        fun place(
            material: String,
            expectedMark: BlockMark?,
        ) = records.recordPlacement(container, key, material, newAttribution, expectation(expectedMark))

        private fun expectation(mark: BlockMark?): BlockMarks.Expected =
            if (mark == null) BlockMarks.Expected.Absent else BlockMarks.Expected.Present(mark)

        fun clear(expectedMark: BlockMark) = records.clearBlockMark(container, key, expectedMark)

        fun edit(
            material: String,
            expectedMark: BlockMark?,
            edit: BlockMarkEdit,
            liveMultipart: Boolean = material == "white_bed",
        ): BlockMarkEditResult.Stored =
            records.editBlockMark(
                container,
                key,
                LiveBlockShape(material, liveMultipart),
                expectation(expectedMark),
                edit,
            )

        fun setMark() {
            records.recordPlacement(container, key, "stone", attribution, BlockMarks.Expected.Absent)
        }
    }

    private class FakePersistentData : InvocationHandler {
        private val values = mutableMapOf<NamespacedKey, StoredValue>()
        var setFailure: RuntimeException? = null
        var repeatedFailure: RuntimeException? = null
        var nextSetFailure = MutationFailure.NONE
        var nextRemoveFailure = MutationFailure.NONE

        val container: PersistentDataContainer =
            Proxy.newProxyInstance(
                PersistentDataContainer::class.java.classLoader,
                arrayOf(PersistentDataContainer::class.java),
                this,
            ) as PersistentDataContainer

        override fun invoke(
            proxy: Any,
            method: Method,
            args: Array<out Any?>?,
        ): Any? {
            val arguments = args.orEmpty()
            val key = arguments.firstOrNull() as? NamespacedKey

            return when (method.name) {
                "has" -> has(key, arguments)
                "get" -> get(key, arguments)
                "set" -> set(key, arguments)
                "remove" -> remove(key)
                "getKeys" -> values.keys.toSet()
                "isEmpty" -> values.isEmpty()
                else -> error("Unexpected PersistentDataContainer call: ${method.name}")
            }
        }

        fun has(key: NamespacedKey): Boolean = key in values

        fun bytes(key: NamespacedKey): ByteArray = values.getValue(key).value as ByteArray

        fun string(key: NamespacedKey): String = values.getValue(key).value as String

        fun putBytes(
            key: NamespacedKey,
            bytes: ByteArray,
        ) {
            values[key] = StoredValue(PersistentDataType.BYTE_ARRAY, bytes.copyOf())
        }

        fun putString(
            key: NamespacedKey,
            value: String,
        ) {
            values[key] = StoredValue(PersistentDataType.STRING, value)
        }

        private fun has(
            key: NamespacedKey?,
            arguments: Array<out Any?>,
        ): Boolean {
            val stored = key?.let(values::get) ?: return false
            return arguments.size == 1 || stored.type == arguments[1]
        }

        private fun get(
            key: NamespacedKey?,
            arguments: Array<out Any?>,
        ): Any? {
            val stored = key?.let(values::get) ?: return null
            return stored.value.takeIf { stored.type == arguments[1] }
        }

        private fun set(
            key: NamespacedKey?,
            arguments: Array<out Any?>,
        ) {
            val failure = nextSetFailure
            nextSetFailure = MutationFailure.NONE
            if (failure == MutationFailure.BEFORE_MUTATION) {
                error("Injected setter failure before mutation")
            }

            values[key ?: error("Missing key")] =
                StoredValue(
                    arguments[1] as PersistentDataType<*, *>,
                    arguments[2]!!,
                )
            setFailure?.let { throw it }
            repeatedFailure?.let { throw it }
            if (failure == MutationFailure.AFTER_MUTATION) {
                error("Injected setter failure after mutation")
            }
        }

        private fun remove(key: NamespacedKey?) {
            val failure = nextRemoveFailure
            nextRemoveFailure = MutationFailure.NONE
            if (failure == MutationFailure.BEFORE_MUTATION) {
                error("Injected remover failure before mutation")
            }

            key?.let(values::remove)
            repeatedFailure?.let { throw it }
            if (failure == MutationFailure.AFTER_MUTATION) {
                error("Injected remover failure after mutation")
            }
        }

        private data class StoredValue(
            val type: PersistentDataType<*, *>,
            val value: Any,
        )
    }

    private enum class MutationFailure {
        NONE,
        BEFORE_MUTATION,
        AFTER_MUTATION,
    }

    private companion object {
        val attribution = BlockAttribution(UUID.fromString("10000000-0000-0000-0000-000000000001"))
        val newAttribution = BlockAttribution(UUID.fromString("10000000-0000-0000-0000-000000000002"))
        val mark = BlockMark("stone", attribution)
    }
}
