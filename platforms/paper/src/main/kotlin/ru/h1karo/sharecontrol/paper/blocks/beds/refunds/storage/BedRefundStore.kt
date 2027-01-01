// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.SaveBedRefund.Conflict
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.SaveBedRefund.PublicationFailure
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.codec.BedRefundRecordCodec
import java.util.UUID
import java.util.logging.Level

/** A rollback after logout belongs to the primary world. A player debit is still required for delivery. */
internal class BedRefundStore(
    private val data: PersistentDataContainer,
    private val log: BedRefundLog,
) {
    private val reported = mutableSetOf<NamespacedKey>()

    fun load(): List<PendingBedRefund> =
        data.keys
            .filter { it.namespace == prefix.namespace && it.key.startsWith(prefix.key) }
            .mapNotNull { key ->
                try {
                    read(key)
                } catch (conflict: Conflict) {
                    report(key, conflict)
                    null
                }
            }

    /** A write may take effect before throwing. A retry accepts only that same record. */
    @Suppress("TooGenericExceptionCaught")
    @Throws(Conflict::class, PublicationFailure::class)
    fun write(refund: PendingBedRefund) {
        val key = key(refund.id)
        try {
            val stored =
                if (data.has(key)) {
                    read(key)
                } else {
                    data.set(key, PersistentDataType.BYTE_ARRAY, BedRefundRecordCodec.encode(refund))
                    check(data.has(key)) { "Bed rollback was not stored" }
                    decode(key, refund.id)
                }

            requireMatching(stored, refund)
            reported.remove(key)
        } catch (conflict: Conflict) {
            throw conflict
        } catch (failure: RuntimeException) {
            throw PublicationFailure(failure)
        }
    }

    fun hasRollback(id: UUID): Boolean = data.has(key(id))

    /** Missing and different debts block credit. An unreadable record raises [Conflict] with its cause. */
    @Throws(Conflict::class)
    fun inspectCredit(
        refund: PendingBedRefund,
        external: Boolean,
    ): Credit {
        val key = key(refund.id)
        val matching = if (external) read(key) == refund else !data.has(key)
        return if (matching && !data.has(placedKey(refund.id))) Credit.ALLOWED else Credit.CONFLICT
    }

    enum class Credit {
        ALLOWED,
        CONFLICT,
    }

    /** Record proof only at a vacant key. Existing bytes always win, even on a mismatch. */
    fun recordPlacementIfAbsent(refund: PendingBedRefund) {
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

    /** Remove only the confirmed debt. Missing, changed or unreadable records raise [Conflict]. */
    @Throws(Conflict::class)
    fun remove(refund: PendingBedRefund) {
        val key = key(refund.id)
        requireMatching(read(key), refund)
        data.remove(key)
        check(!data.has(key)) { "Bed rollback removal was not confirmed" }
        reported.remove(key)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun read(key: NamespacedKey): PendingBedRefund? =
        try {
            val id = UUID.fromString(key.key.removePrefix(prefix.key))
            require(key == key(id))
            if (data.has(key)) decode(key, id) else null
        } catch (failure: RuntimeException) {
            throw Conflict(failure)
        }

    private fun decode(
        key: NamespacedKey,
        id: UUID,
    ): PendingBedRefund {
        val encoded = requireNotNull(data.get(key, PersistentDataType.BYTE_ARRAY))
        return BedRefundRecordCodec.decode(id, encoded)
    }

    private fun report(
        key: NamespacedKey,
        conflict: Conflict,
    ) {
        val cause = conflict.cause ?: return
        val first = reported.add(key)
        if (first) {
            log.report(Level.WARNING, "Cannot read bed rollback $key. Preserve the world for recovery.", cause)
        }
    }

    private companion object {
        val prefix = requireNotNull(NamespacedKey.fromString("sharecontrol:bed_refund_rollback_"))

        fun requireMatching(
            stored: PendingBedRefund?,
            refund: PendingBedRefund,
        ) {
            if (stored != refund) {
                throw Conflict()
            }
        }

        fun key(id: UUID): NamespacedKey = requireNotNull(NamespacedKey.fromString("$prefix$id"))

        fun placedKey(id: UUID): NamespacedKey {
            val name = "sharecontrol:bed_refund_placed_$id"
            return requireNotNull(NamespacedKey.fromString(name))
        }
    }
}
