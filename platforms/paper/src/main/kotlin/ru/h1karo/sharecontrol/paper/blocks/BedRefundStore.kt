// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.inventory.ItemData
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger

internal data class PendingBedRefund(
    val id: UUID,
    val playerId: UUID,
    val mainHandSlot: Int?,
    val mode: PlayerMode?,
    val item: ItemData,
) {
    fun decodeItem(): ItemStack =
        ItemStack.deserializeBytes(item.bytes()).also {
            require(!it.isEmpty && it.amount == 1)
        }
}

/** A rollback after logout belongs to the primary world. A player debit is still required for delivery. */
internal class BedRefundStore(
    private val data: PersistentDataContainer,
    private val logger: Logger,
) {
    fun load(): List<PendingBedRefund> =
        data.keys
            .filter { it.namespace == prefix.namespace && it.key.startsWith(prefix.key) }
            .mapNotNull(::read)

    fun write(refund: PendingBedRefund): Boolean {
        val key = key(refund.id)
        if (data.has(key)) {
            return read(key) == refund
        }

        data.set(key, PersistentDataType.BYTE_ARRAY, BedRefundRecordCodec.encode(refund))
        return true
    }

    fun hasRollback(id: UUID): Boolean = data.has(key(id))

    fun permitsCredit(
        refund: PendingBedRefund,
        external: Boolean,
    ): Boolean {
        val key = key(refund.id)
        val matching = if (external) read(key) == refund else !data.has(key)
        return matching && !data.has(placedKey(refund.id))
    }

    fun recordPlacement(refund: PendingBedRefund) {
        val key = placedKey(refund.id)
        if (!data.has(key)) {
            data.set(key, PersistentDataType.BYTE_ARRAY, BedRefundRecordCodec.encode(refund))
        }
    }

    fun confirmsPlacement(
        id: UUID,
        bytes: ByteArray,
    ): Boolean {
        val placed = placedKey(id)
        val committed = !data.has(key(id)) && data.has(placed, PersistentDataType.BYTE_ARRAY)
        return committed && data.get(placed, PersistentDataType.BYTE_ARRAY)?.contentEquals(bytes) == true
    }

    fun retirePlacement(id: UUID) {
        data.remove(placedKey(id))
    }

    private fun placedKey(id: UUID): NamespacedKey {
        val name = "sharecontrol:bed_refund_placed_$id"
        return requireNotNull(NamespacedKey.fromString(name))
    }

    fun remove(refund: PendingBedRefund): Boolean {
        val key = key(refund.id)
        if (read(key) != refund) {
            return false
        }

        data.remove(key)
        return true
    }

    @Suppress("TooGenericExceptionCaught")
    private fun read(key: NamespacedKey): PendingBedRefund? =
        try {
            val id = UUID.fromString(key.key.removePrefix(prefix.key))
            require(key == key(id))
            val encoded = requireNotNull(data.get(key, PersistentDataType.BYTE_ARRAY))
            BedRefundRecordCodec.decode(id, encoded)
        } catch (failure: RuntimeException) {
            logger.log(Level.WARNING, "Cannot read bed rollback $key. Preserve the world for recovery.", failure)
            null
        }

    private fun key(id: UUID): NamespacedKey = requireNotNull(NamespacedKey.fromString("$prefix$id"))

    private companion object {
        val prefix = requireNotNull(NamespacedKey.fromString("sharecontrol:bed_refund_rollback_"))
    }
}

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
        data.put(bedRefundModeCode(refund.mode).toByte())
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
        val mode = decodeMode(data.get().toInt())
        val item = ByteArray(data.remaining()).also { data.get(it) }
        return PendingBedRefund(id, playerId, slot.takeUnless { it == OFF_HAND }, mode, ItemData(item))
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

private const val MANUAL_MODE = 0
private const val SURVIVAL_MODE = 1
private const val CREATIVE_MODE = 2
private const val ADVENTURE_MODE = 3

internal fun bedRefundModeCode(mode: PlayerMode?): Int =
    when (mode) {
        null -> MANUAL_MODE
        PlayerMode.SURVIVAL -> SURVIVAL_MODE
        PlayerMode.CREATIVE -> CREATIVE_MODE
        PlayerMode.ADVENTURE -> ADVENTURE_MODE
        PlayerMode.SPECTATOR -> error("Spectator cannot own a bed refund")
    }

private fun decodeMode(code: Int): PlayerMode? =
    when (code) {
        MANUAL_MODE -> null
        SURVIVAL_MODE -> PlayerMode.SURVIVAL
        CREATIVE_MODE -> PlayerMode.CREATIVE
        ADVENTURE_MODE -> PlayerMode.ADVENTURE
        else -> throw IllegalArgumentException("Unknown bed refund mode $code")
    }
