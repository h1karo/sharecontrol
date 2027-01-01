// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.inventory.ItemData
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.SaveBedRefund.Conflict
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.SaveBedRefund.PublicationFailure
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.codec.BedRefundReceiptCodec
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.codec.BedRefundRecordCodec
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundStore.Credit
import ru.h1karo.sharecontrol.paper.testing.TestPersistentData
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID
import java.util.logging.Logger

internal class BedRefundStoreTest {
    private val refund =
        PendingBedRefund(
            id = UUID.fromString("ba740c4e-bf6b-465f-94b0-dff7d28cacc8"),
            playerId = UUID.fromString("36a80079-18c7-439d-b06f-9d79ca220a2f"),
            mainHandSlot = 4,
            mode = PlayerMode.ADVENTURE,
            item = ItemData(byteArrayOf(1, 2, 3)),
        )

    @Test
    fun retriesUnconfirmedWorldPublicationWithoutRewritingMatchingProgress() {
        val log = BedRefundLog(Logger.getAnonymousLogger())
        for (fault in WriteFault.entries) {
            val provider = InterruptedWrite(fault)
            val store = BedRefundStore(provider.container(), log)
            val failure = assertThrows(PublicationFailure::class.java) { store.write(refund) }
            if (fault != WriteFault.SILENT) {
                assertEquals(provider.failure, failure.cause)
            }

            val saved = if (fault == WriteFault.AFTER) listOf(refund) else emptyList()
            assertEquals(saved, store.load())
            store.write(refund)
            assertEquals(listOf(refund), store.load())
            assertEquals(1, provider.writes)
        }
    }

    private enum class WriteFault { BEFORE, AFTER, SILENT }

    private class InterruptedWrite(
        private var fault: WriteFault?,
    ) : TestPersistentData() {
        val failure = IllegalStateException("interrupted rollback publication")
        var writes = 0

        override fun write(
            key: NamespacedKey,
            type: PersistentDataType<*, *>,
            value: Any,
        ) {
            val current = fault
            fault = null
            when (current) {
                WriteFault.BEFORE -> throw failure
                WriteFault.SILENT -> return
                else -> Unit
            }

            super.write(key, type, value)
            writes++
            if (current == WriteFault.AFTER) {
                throw failure
            }
        }
    }

    @Test
    fun encodesTheFixedFormatAndRejectsChangedRecordBytes() {
        val fixedFormat =
            "0000000336a8007918c7439db06f9d79ca220a2f0403010203" +
                "3185493e40dd040258c899e71821674c04ff9f6228914cda307d02753551a207"
        val fixed = HexFormat.of().parseHex(fixedFormat)
        val encoded = BedRefundRecordCodec.encode(refund)
        assertArrayEquals(fixed, encoded)
        assertEquals(refund, BedRefundRecordCodec.decode(refund.id, fixed))

        for (index in encoded.indices) {
            val corrupt = encoded.copyOf()
            corrupt[index] = (corrupt[index].toInt() xor 1).toByte()
            assertThrows(IllegalArgumentException::class.java) { BedRefundRecordCodec.decode(refund.id, corrupt) }
        }

        assertThrows(IllegalArgumentException::class.java) { BedRefundRecordCodec.decode(refund.playerId, encoded) }
    }

    @Test
    fun reopensTheWorldRollbackAndPreservesMismatchedData() {
        val data = TestPersistentData().container()
        val logger = BedRefundLog(Logger.getAnonymousLogger().apply { useParentHandlers = false })
        val store = BedRefundStore(data, logger)
        store.write(refund)
        store.write(refund)
        val reopened = BedRefundStore(data, logger)
        assertEquals(listOf(refund), reopened.load())
        val another = refund.copy(mode = PlayerMode.SURVIVAL)
        assertThrows(Conflict::class.java) { reopened.write(another) }
        assertThrows(Conflict::class.java) { reopened.remove(another) }
        assertEquals(Credit.ALLOWED, reopened.inspectCredit(refund, external = true))
        assertEquals(Credit.CONFLICT, reopened.inspectCredit(another, external = true))
        assertEquals(Credit.CONFLICT, reopened.inspectCredit(refund, external = false))

        val key = data.keys.single()
        val corrupt = byteArrayOf(0, 0, 0, 2)
        data.set(key, PersistentDataType.BYTE_ARRAY, corrupt)
        assertTrue(reopened.load().isEmpty())
        assertThrows(Conflict::class.java) { reopened.write(refund) }
        val unreadable = assertThrows(Conflict::class.java) { reopened.remove(refund) }
        assertTrue(unreadable.cause is IllegalArgumentException)
        assertArrayEquals(corrupt, data.get(key, PersistentDataType.BYTE_ARRAY))

        data.remove(key)
        assertEquals(Credit.CONFLICT, reopened.inspectCredit(refund, external = true))
        val missing = assertThrows(Conflict::class.java) { reopened.remove(refund) }
        assertEquals(null, missing.cause)
    }

    @Test
    fun onlyAVacantPlacementKeyAcceptsNewProof() {
        val entries = TestPersistentData().container()
        val logger = BedRefundLog(Logger.getAnonymousLogger().apply { useParentHandlers = false })
        val reopened = BedRefundStore(entries, logger)
        val another = refund.copy(mode = PlayerMode.SURVIVAL)
        val corrupt = byteArrayOf(0, 0, 0, 2)
        reopened.recordPlacementIfAbsent(refund)
        val bytes = BedRefundRecordCodec.encode(refund)
        assertTrue(reopened.confirmsPlacement(refund.id, bytes))
        assertEquals(Credit.CONFLICT, reopened.inspectCredit(refund, external = false))
        reopened.recordPlacementIfAbsent(another)
        assertTrue(reopened.confirmsPlacement(refund.id, bytes))

        val placed = entries.keys.single()
        entries.set(placed, PersistentDataType.STRING, "unknown")
        reopened.recordPlacementIfAbsent(refund)
        assertFalse(reopened.confirmsPlacement(refund.id, bytes))
        assertEquals("unknown", entries.get(placed, PersistentDataType.STRING))

        entries.set(placed, PersistentDataType.BYTE_ARRAY, corrupt)
        reopened.recordPlacementIfAbsent(refund)
        assertArrayEquals(corrupt, entries.get(placed, PersistentDataType.BYTE_ARRAY))
        entries.set(placed, PersistentDataType.BYTE_ARRAY, bytes)
        reopened.retirePlacement(refund.id)
        assertTrue(entries.isEmpty)
    }

    @Test
    fun acceptsOnlyOriginalHandSlotsAndKnownModesInVersionThree() {
        for (slot in listOf(null, 0, 8)) {
            val value = refund.copy(mainHandSlot = slot)
            val bytes = BedRefundRecordCodec.encode(value)
            assertEquals(value, BedRefundRecordCodec.decode(refund.id, bytes))
        }

        for (slot in listOf(-2, 9, 35)) {
            assertThrows(IllegalArgumentException::class.java) {
                BedRefundRecordCodec.encode(refund.copy(mainHandSlot = slot))
            }
        }

        for (bytes in listOf(record(version = 2), record(slot = 9), record(slot = -2), record(mode = 4))) {
            assertThrows(IllegalArgumentException::class.java) { BedRefundRecordCodec.decode(refund.id, bytes) }
        }
    }

    private fun record(
        version: Int = 3,
        slot: Int = 4,
        mode: Int = 3,
    ): ByteArray {
        val payload = HexFormat.of().parseHex("0000000336a8007918c7439db06f9d79ca220a2f0403010203")
        payload[3] = version.toByte()
        payload[20] = slot.toByte()
        payload[21] = mode.toByte()
        val checksum = MessageDigest.getInstance("SHA-256")
        checksum.update(refund.id.toString().toByteArray())
        return payload + checksum.digest(payload)
    }

    @Test
    fun receiptIdentifiesTheCreditedSlotAndModeIndependentlyOfTheOriginalHand() {
        for (slot in listOf(-1, 0, 8, 9, 35)) {
            val bytes = byteArrayOf(1, 3, slot.toByte())
            assertTrue(BedRefundReceiptCodec.matches(refund, bytes))
            assertArrayEquals(bytes, BedRefundReceiptCodec.encode(refund, slot))
        }

        val invalid =
            listOf(
                byteArrayOf(1, 3),
                byteArrayOf(1, 3, 0, 0),
                byteArrayOf(2, 3, 0),
                byteArrayOf(1, 4, 0),
                byteArrayOf(1, 1, 0),
                byteArrayOf(1, 3, -2),
                byteArrayOf(1, 3, 36),
            )
        for (receipt in invalid) {
            assertFalse(BedRefundReceiptCodec.matches(refund, receipt))
        }
    }
}
