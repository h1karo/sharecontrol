// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.inventory.ItemData
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund
import java.lang.reflect.Proxy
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
    fun encodesTheFixedFormatAndRejectsChangedRecordBytes() {
        val fixedFormat =
            "0000000336a8007918c7439db06f9d79ca220a2f0403010203" +
                "3185493e40dd040258c899e71821674c04ff9f6228914cda307d02753551a207"
        val encoded = BedRefundRecordCodec.encode(refund)
        assertArrayEquals(HexFormat.of().parseHex(fixedFormat), encoded)
        assertEquals(refund, BedRefundRecordCodec.decode(refund.id, encoded))

        for (index in encoded.indices) {
            val corrupt = encoded.copyOf()
            corrupt[index] = (corrupt[index].toInt() xor 1).toByte()
            assertThrows(IllegalArgumentException::class.java) { BedRefundRecordCodec.decode(refund.id, corrupt) }
        }

        assertThrows(IllegalArgumentException::class.java) { BedRefundRecordCodec.decode(refund.playerId, encoded) }
    }

    @Test
    fun reopensTheWorldRollbackAndPreservesMismatchedData() {
        val entries = mutableMapOf<NamespacedKey, ByteArray>()
        val data =
            Proxy.newProxyInstance(
                javaClass.classLoader,
                arrayOf(PersistentDataContainer::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "getKeys" -> entries.keys
                    "has" -> entries.containsKey(args[0])
                    "get" -> entries[args[0]]
                    "set" -> entries.put(args[0] as NamespacedKey, args[2] as ByteArray)
                    "remove" -> entries.remove(args[0])
                    else -> error(method.name)
                }
            } as PersistentDataContainer
        val logger = Logger.getAnonymousLogger().apply { useParentHandlers = false }
        val store = BedRefundStore(data, logger)
        assertTrue(store.write(refund))
        assertTrue(store.write(refund))
        val reopened = BedRefundStore(data, logger)
        assertEquals(listOf(refund), reopened.load())
        val another = refund.copy(mode = PlayerMode.SURVIVAL)
        assertFalse(reopened.write(another))
        assertFalse(reopened.remove(another))
        assertTrue(reopened.permitsCredit(refund, external = true))
        assertFalse(reopened.permitsCredit(another, external = true))
        assertFalse(reopened.permitsCredit(refund, external = false))

        val key = entries.keys.single()
        val corrupt = byteArrayOf(0, 0, 0, 2)
        entries[key] = corrupt
        assertTrue(reopened.load().isEmpty())
        assertFalse(reopened.write(refund))
        assertFalse(reopened.remove(refund))
        assertArrayEquals(corrupt, entries[key])

        entries.clear()
        reopened.recordPlacement(refund)
        val bytes = BedRefundRecordCodec.encode(refund)
        assertTrue(reopened.confirmsPlacement(refund.id, bytes))
        assertFalse(reopened.permitsCredit(refund, external = false))
        reopened.retirePlacement(refund.id)
        assertTrue(entries.isEmpty())
    }
}
