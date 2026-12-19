// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.BlockMarkEdit
import ru.h1karo.sharecontrol.core.blocks.BlockMarkEditResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.ClearBlockMarkResult
import ru.h1karo.sharecontrol.core.blocks.StoredMarkSetResult
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.UUID

internal class ChunkBlockMarkRecordsTest {
    @Test
    fun readsSetsAndConditionallyClearsTheStoredMark() {
        val fixture = RecordFixture()

        assertEquals(BlockMarkReadResult.Unmarked, fixture.records.read(fixture.container, fixture.key, "stone"))
        assertEquals(
            StoredMarkSetResult.Marked,
            fixture.records.setBlockMark(fixture.container, fixture.key, "stone", attribution),
        )
        val storedMark = fixture.readMark()
        assertEquals(mark, storedMark.copy(revision = null))
        assertNotNull(storedMark.revision)
        assertEquals(
            StoredMarkSetResult.AlreadyMarked,
            fixture.records.setBlockMark(fixture.container, fixture.key, "stone", newAttribution),
        )
        assertEquals(storedMark, fixture.readMark())
        assertEquals(
            StoredMarkSetResult.MaterialChanged,
            fixture.records.setBlockMark(fixture.container, fixture.key, "dirt", attribution),
        )
        assertEquals(
            ClearBlockMarkResult.MaterialMismatch,
            fixture.records.clearBlockMark(fixture.container, fixture.key, "dirt"),
        )
        assertEquals(
            ClearBlockMarkResult.Cleared,
            fixture.records.clearBlockMark(fixture.container, fixture.key, "stone"),
        )
        assertEquals(BlockMarkReadResult.Unmarked, fixture.records.read(fixture.container, fixture.key, "stone"))
        assertFalse(fixture.data.has(fixture.key))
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

            assertEquals(
                StoredMarkSetResult.Unavailable,
                fixture.records.setBlockMark(fixture.container, fixture.key, "stone", attribution),
                "set failure $failureMoment",
            )

            assertFalse(fixture.data.has(fixture.key), "record after set failure $failureMoment")
        }
    }

    @Test
    fun recordsAnAcceptedCreativePlacementOverALegacyMark() {
        val fixture = RecordFixture()
        fixture.data.putBytes(fixture.key, BlockMarkCodec.encode(mark))

        assertEquals(
            StoredMarkSetResult.Marked,
            fixture.place("stone", mark),
        )

        val replacement = fixture.readMark()
        assertEquals(newAttribution, replacement.attribution)
        assertNotNull(replacement.revision)
        assertEquals(ClearBlockMarkResult.MaterialMismatch, fixture.clear(mark))
        assertEquals(replacement, fixture.readMark())
    }

    @Test
    fun acceptsReplacementMaterialAndPreservesANewerSameMaterialMark() {
        val fixture = RecordFixture()
        fixture.setMark()
        val old = fixture.readMark()

        assertEquals(StoredMarkSetResult.Marked, fixture.place("glass", old))
        val firstGlass = fixture.readMark("glass")
        assertEquals(StoredMarkSetResult.Marked, fixture.place("glass", firstGlass))

        val secondGlass = fixture.readMark("glass")
        assertEquals(firstGlass.copy(revision = secondGlass.revision), secondGlass)
        assertNotEquals(firstGlass.revision, secondGlass.revision)
        assertEquals(StoredMarkSetResult.MaterialChanged, fixture.place("stone", firstGlass))
        assertEquals(ClearBlockMarkResult.MaterialMismatch, fixture.clear(firstGlass))
        assertEquals(secondGlass, fixture.readMark("glass"))
        assertEquals(ClearBlockMarkResult.Cleared, fixture.clear(secondGlass))
    }

    @Test
    fun restoresTheExactPriorRecordWhenReplacementWritesAndThrows() {
        val fixture = RecordFixture()
        val originalBytes = BlockMarkCodec.encode(mark)
        fixture.data.putBytes(fixture.key, originalBytes)
        fixture.data.nextSetFailure = MutationFailure.AFTER_MUTATION

        assertEquals(StoredMarkSetResult.Unavailable, fixture.place("glass", mark))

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

        assertEquals(BlockMarkEditResult.RecordChanged, fixture.edit("stone", old, BlockMarkEdit.Mark(newAttribution)))
        assertEquals(BlockMarkEditResult.RecordChanged, fixture.edit("glass", old, BlockMarkEdit.Clear))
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

        val setResult = fixture.edit("glass", mark, BlockMarkEdit.Mark(newAttribution))

        assertEquals(BlockMarkEditResult.Unavailable, setResult)
        assertTrue(priorBytes.contentEquals(fixture.data.bytes(fixture.key)))

        fixture.data.nextRemoveFailure = MutationFailure.AFTER_MUTATION
        val clearResult = fixture.edit("glass", mark, BlockMarkEdit.Clear)

        assertEquals(BlockMarkEditResult.Unavailable, clearResult)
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

            assertEquals(
                ClearBlockMarkResult.Unavailable,
                fixture.records.clearBlockMark(fixture.container, fixture.key, "stone"),
                "remove failure $failureMoment",
            )

            assertTrue(originalBytes.contentEquals(fixture.data.bytes(fixture.key)))
            assertEquals(
                BlockMarkReadResult.Marked(storedMark),
                fixture.records.read(fixture.container, fixture.key, "stone"),
            )
        }
    }

    private fun assertUnavailableRecord(fixture: RecordFixture) {
        assertEquals(BlockMarkReadResult.Unavailable, fixture.records.read(fixture.container, fixture.key, "stone"))
        assertEquals(
            StoredMarkSetResult.Unavailable,
            fixture.records.setBlockMark(fixture.container, fixture.key, "stone", attribution),
        )
        assertEquals(
            ClearBlockMarkResult.Unavailable,
            fixture.records.clearBlockMark(fixture.container, fixture.key, "stone"),
        )
        assertEquals(StoredMarkSetResult.Unavailable, fixture.place("stone", null))
        assertEquals(BlockMarkEditResult.Unavailable, fixture.edit("stone", null, BlockMarkEdit.Mark(attribution)))
        assertEquals(BlockMarkEditResult.Unavailable, fixture.edit("stone", null, BlockMarkEdit.Clear))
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
        ): StoredMarkSetResult = records.recordPlacement(container, key, material, newAttribution, expectedMark)

        fun clear(expectedMark: BlockMark): ClearBlockMarkResult = records.clearBlockMark(container, key, expectedMark)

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
                expectedMark,
                edit,
            )

        fun setMark() {
            assertEquals(
                StoredMarkSetResult.Marked,
                records.setBlockMark(container, key, "stone", attribution),
            )
        }
    }

    private class FakePersistentData : InvocationHandler {
        private val values = mutableMapOf<NamespacedKey, StoredValue>()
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
