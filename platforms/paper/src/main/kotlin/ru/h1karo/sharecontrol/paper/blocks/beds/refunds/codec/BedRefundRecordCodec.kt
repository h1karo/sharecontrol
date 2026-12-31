// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds.refunds.codec

import ru.h1karo.sharecontrol.core.profiles.inventory.ItemData
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID

internal object BedRefundRecordCodec {
    const val VERSION = 3
    private const val HEADER_BYTES = Int.SIZE_BYTES + 2 * Long.SIZE_BYTES + 2 * Byte.SIZE_BYTES
    private const val CHECKSUM_BYTES = 32
    private const val MAX_ITEM_BYTES = 2_097_152
    const val MAX_RECORD_BYTES = HEADER_BYTES + MAX_ITEM_BYTES + CHECKSUM_BYTES
    private const val OFF_HAND = -1
    private const val LAST_HOTBAR_SLOT = 8

    fun encode(refund: PendingBedRefund): ByteArray {
        val item = refund.item.bytes()
        require(item.size in 1..MAX_ITEM_BYTES) { "Invalid bed refund item record size" }
        require(refund.mainHandSlot == null || refund.mainHandSlot in 0..LAST_HOTBAR_SLOT)

        val encoded = ByteArray(HEADER_BYTES + item.size + CHECKSUM_BYTES)
        val data = ByteBuffer.wrap(encoded)
        data.putInt(VERSION)
        data.putLong(refund.playerId.mostSignificantBits)
        data.putLong(refund.playerId.leastSignificantBits)
        data.put((refund.mainHandSlot ?: OFF_HAND).toByte())
        data.put(BedRefundModeCodec.encode(refund.mode).toByte())
        data.put(item)
        data.put(checksum(refund.id, encoded, data.position()))
        return encoded
    }

    fun decode(
        id: UUID,
        encoded: ByteArray,
    ): PendingBedRefund {
        require(encoded.size in (HEADER_BYTES + CHECKSUM_BYTES + 1)..MAX_RECORD_BYTES) { "Invalid bed refund size" }
        val payloadSize = encoded.size - CHECKSUM_BYTES
        val expected = encoded.copyOfRange(payloadSize, encoded.size)
        require(expected.contentEquals(checksum(id, encoded, payloadSize))) { "Bed refund checksum does not match" }

        val data = ByteBuffer.wrap(encoded, 0, payloadSize)
        require(data.int == VERSION) { "Unsupported bed refund format" }
        val playerId = UUID(data.long, data.long)
        val slot = data.get().toInt()
        require(slot in OFF_HAND..LAST_HOTBAR_SLOT) { "Invalid hand slot $slot" }
        val mode = BedRefundModeCodec.decode(data.get().toInt())
        val item = ByteArray(data.remaining()).also { data.get(it) }
        val hand = slot.takeUnless { it == OFF_HAND }
        return PendingBedRefund(id = id, playerId = playerId, hand, mode, ItemData(item))
    }

    private fun checksum(
        id: UUID,
        encoded: ByteArray,
        payloadSize: Int,
    ): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(id.toString().toByteArray(Charsets.US_ASCII))
        digest.update(encoded, 0, payloadSize)
        return digest.digest()
    }
}
