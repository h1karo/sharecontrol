// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.mining

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import ru.h1karo.sharecontrol.paper.blocks.mining.BedCleanupPublication.Failure
import ru.h1karo.sharecontrol.paper.testing.TestPersistentData

internal class BedCleanupPublicationTest {
    private val key = NamespacedKey("sharecontrol", "bed_cleanup_probe")
    private val bytes = byteArrayOf(3, 5, 7)
    private val publication = BedCleanupPublication()
    private val data = Store()

    @Test
    fun missingWriteRetainsReservationUntilAnExactReadback() {
        data.fault = Fault.IGNORE
        assertFalse(assertThrows<Failure> { publish() }.confirmed)
        data.fault = Fault.BEFORE
        val before = assertThrows<Failure> { publish() }
        assertFalse(before.confirmed)
        assertSame(data.error, before.cause)
        assertFalse(data.has(key))

        data.fault = Fault.AFTER
        val after = assertThrows<Failure> { publish() }
        assertTrue(after.confirmed)
        assertSame(data.error, after.cause)
        assertArrayEquals(bytes, data.bytes(key))
        assertTrue(data.error.suppressed.isEmpty())
    }

    @Test
    fun onlyTheAttemptThatIssuedTheWriteCanConfirmItAfterAnInterruptedReadback() {
        data.fault = Fault.AFTER
        data.failRead = true
        val failure = assertThrows<Failure> { publish() }
        assertFalse(failure.confirmed)
        assertSame(data.error, failure.cause)
        assertSame(data.error, failure.suppressed.single())
        assertTrue(data.error.suppressed.isEmpty())

        data.failRead = false
        assertFalse(assertThrows<Failure> { BedCleanupPublication().publish(data.container(), key, bytes) }.confirmed)
        publish()
        assertEquals(1, data.writes)
        assertArrayEquals(bytes, data.bytes(key))
    }

    @Test
    fun changedOrUnreadableIntentCannotBeClaimedOrOverwritten() {
        data.failRead = true
        assertFalse(assertThrows<Failure> { publish() }.confirmed)
        data.failRead = false
        val replacement = byteArrayOf(3, 5, 9)
        data.putBytes(key, replacement)
        assertFalse(assertThrows<Failure> { publish() }.confirmed)
        assertArrayEquals(replacement, data.bytes(key))
        data.putString(key, "unknown")
        assertFalse(assertThrows<Failure> { publish() }.confirmed)
        assertEquals("unknown", data.string(key))
        assertEquals(1, data.writes)
    }

    private fun publish() = publication.publish(data.container(), key, bytes)

    private enum class Fault { NONE, IGNORE, BEFORE, AFTER }

    private class Store : TestPersistentData() {
        val error = IllegalStateException("store")
        var fault = Fault.NONE
        var failRead = false
        var writes = 0

        override fun write(
            key: NamespacedKey,
            type: PersistentDataType<*, *>,
            value: Any,
        ) {
            writes++
            when (fault) {
                Fault.IGNORE -> return
                Fault.BEFORE -> throw error
                else -> super.write(key, type, value)
            }

            if (fault == Fault.AFTER) {
                throw error
            }
        }

        override fun read(
            key: NamespacedKey,
            type: PersistentDataType<*, *>,
        ): Any? {
            if (failRead) {
                throw error
            }

            return super.read(key, type)
        }
    }
}
