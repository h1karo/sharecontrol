// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.BlockMark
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
        assertEquals(BlockMarkReadResult.Marked(mark), fixture.records.read(fixture.container, fixture.key, "stone"))
        assertEquals(
            StoredMarkSetResult.AlreadyMarked,
            fixture.records.setBlockMark(fixture.container, fixture.key, "stone", attribution),
        )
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

        assertEquals(
            BlockMarkReadResult.MaterialMismatch(mark),
            fixture.records.read(fixture.container, fixture.key, "dirt"),
        )

        assertTrue(originalBytes.contentEquals(fixture.data.bytes(fixture.key)))
    }

    @Test
    fun leavesAnUnknownVersionRecordUntouched() {
        val fixture = RecordFixture()
        val unknownVersion = BlockMarkCodec.encode(mark).also { it[7] = 2 }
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
    fun preservesTheOriginalRecordWhenRemoveThrowsBeforeOrAfterMutation() {
        for (failureMoment in listOf(MutationFailure.BEFORE_MUTATION, MutationFailure.AFTER_MUTATION)) {
            val fixture = RecordFixture()
            fixture.setMark()
            val originalBytes = fixture.data.bytes(fixture.key)
            fixture.data.nextRemoveFailure = failureMoment

            assertEquals(
                ClearBlockMarkResult.Unavailable,
                fixture.records.clearBlockMark(fixture.container, fixture.key, "stone"),
                "remove failure $failureMoment",
            )

            assertTrue(originalBytes.contentEquals(fixture.data.bytes(fixture.key)))
            assertEquals(
                BlockMarkReadResult.Marked(mark),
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
    }

    private class RecordFixture {
        val key = NamespacedKey("sharecontrol", "block_mark_-17_-64_33")
        val data = FakePersistentData()
        val container = data.container
        val records = ChunkBlockMarkRecords()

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
        val mark = BlockMark("stone", attribution)
    }
}
