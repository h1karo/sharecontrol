// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage

import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.codec.BedRefundRecordCodec
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundSaves.Reads
import ru.h1karo.sharecontrol.paper.storage.saves.SavedPlayerEvidence
import ru.h1karo.sharecontrol.paper.storage.saves.SavedPlayerEvidence.SavedMarker
import java.util.UUID
import java.util.logging.Level

/** The debit record checkpoints with the inventory. Only a separate rollback record makes it payable. */
internal class BedRefundEvidence(
    private val keys: BedRefundPlayerKeys,
    private val saves: BedRefundSaves,
    private val log: BedRefundLog,
) {
    fun recordDebit(
        player: Player,
        refund: PendingBedRefund,
    ) {
        val bytes = BedRefundRecordCodec.encode(refund)
        require(player.uniqueId == refund.playerId)
        val key = keys.debit(refund.id)
        val data = player.persistentDataContainer
        if (!data.has(key)) {
            data.set(key, PersistentDataType.BYTE_ARRAY, bytes)
        }

        check(player.hasEvidence(key, bytes)) { "Cannot confirm bed debit" }
    }

    fun checkpoint(
        reads: Reads,
        player: Player,
        refund: PendingBedRefund,
    ): Debit {
        val bytes = BedRefundRecordCodec.encode(refund)
        val debit = keys.debit(refund.id)
        val due = keys.due(refund.id)
        val data = player.persistentDataContainer
        val conflict = data.has(due) && !player.hasEvidence(due, bytes)
        if (conflict || !player.hasEvidence(debit, bytes)) {
            return Debit.UNVERIFIED
        }

        if (!data.has(due)) {
            data.set(due, PersistentDataType.BYTE_ARRAY, bytes)
        }

        check(player.hasEvidence(due, bytes)) { "Cannot confirm bed refund due marker" }
        val expected = mapOf(debit to bytes, due to bytes)
        val before = reads.readAndCollectFailure(player.uniqueId)
        return when {
            before.containsAll(expected) -> {
                Debit.VERIFIED
            }

            before.canSave(player, keys, refund.id, expected) -> {
                player.saveData()
                val saved = reads.readAndCollectFailure(player.uniqueId)
                Debit.from(saved.containsAll(expected))
            }

            else -> {
                Debit.UNVERIFIED
            }
        }
    }

    fun inspectSavedDebit(
        saved: SavedPlayerEvidence,
        refund: PendingBedRefund,
    ): Debit {
        val key = keys.debit(refund.id)
        val bytes = BedRefundRecordCodec.encode(refund)
        val legacy = keys.legacy(refund.id)
        return Debit.from(saved.contains(key, bytes) && saved.marker(legacy) == SavedMarker.Missing)
    }

    /** Keep the original marker requirements for a fresh read after saving a receipt. */
    class DebitCheck(
        val saved: SavedPlayerEvidence,
        private val expected: Map<NamespacedKey, ByteArray>,
        private val legacy: NamespacedKey,
        private val absentDue: NamespacedKey?,
    ) {
        fun matches(snapshot: SavedPlayerEvidence): Boolean {
            val dueMatches = absentDue == null || snapshot.marker(absentDue) == SavedMarker.Missing
            return dueMatches && snapshot.marker(legacy) == SavedMarker.Missing && snapshot.containsAll(expected)
        }
    }

    /** Return the primary snapshot that proved the debit so receipt checks see the same save. */
    fun findVerifiedDebit(
        reads: Reads,
        player: Player,
        refund: PendingBedRefund,
        externalRollback: Boolean,
    ): DebitCheck? {
        val bytes = BedRefundRecordCodec.encode(refund)
        val debit = keys.debit(refund.id)
        val due = keys.due(refund.id)
        val data = player.persistentDataContainer
        val legacy = keys.legacy(refund.id)
        if (data.has(legacy)) {
            return null
        }

        val externalOnly = externalRollback && !data.has(due)
        val expected = if (externalOnly) mapOf(debit to bytes) else mapOf(debit to bytes, due to bytes)
        val matches = expected.all { (key, value) -> player.hasEvidence(key, value) }
        return if (matches) {
            val saved = reads.readAndCollectFailure(player.uniqueId)
            val check = DebitCheck(saved, expected, legacy, if (externalOnly) due else null)
            check.takeIf { it.matches(saved) }
        } else {
            null
        }
    }

    enum class Debit {
        VERIFIED,
        UNVERIFIED,
        ;

        companion object {
            fun from(matches: Boolean): Debit = if (matches) VERIFIED else UNVERIFIED
        }
    }

    fun reconcilePlacements(
        player: Player,
        store: BedRefundStore,
    ) {
        val data = player.persistentDataContainer
        val debitPrefix = keys.debitPrefix()
        val debits = data.keys.filter { it.namespace == debitPrefix.namespace && it.key.startsWith(debitPrefix.key) }
        for (key in debits) {
            reconcilePlacement(player, key, store)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun reconcilePlacement(
        player: Player,
        key: NamespacedKey,
        store: BedRefundStore,
    ) {
        try {
            val id = UUID.fromString(key.key.removePrefix(BedRefundPlayerKeys.DEBIT_PREFIX))
            val data = player.persistentDataContainer
            val bytes = requireNotNull(data.get(key, PersistentDataType.BYTE_ARRAY))
            val debit = BedRefundRecordCodec.decode(id, bytes)
            require(key == keys.debit(id) && debit.playerId == player.uniqueId)
            if (data.has(keys.due(id)) || store.hasRollback(id)) {
                return
            }

            if (store.confirmsPlacement(id, bytes)) {
                saves.retireDebit(player, key, bytes)
                store.retirePlacement(id)
            } else {
                val message = "Unmatched bed debit $id for ${player.uniqueId}. Check the placement outcome."
                log.report(Level.WARNING, message)
            }
        } catch (failure: RuntimeException) {
            log.report(Level.WARNING, "Cannot reconcile bed debit $key for ${player.uniqueId}.", failure)
        }
    }

    fun readPendingRollbacks(
        player: Player,
        clearing: List<UUID>,
    ): List<PendingBedRefund> {
        val confirmed = clearing.mapTo(mutableSetOf(), keys::due)
        val duePrefix = keys.duePrefix()
        return player.persistentDataContainer.keys
            .filter { it.namespace == duePrefix.namespace && it.key.startsWith(duePrefix.key) }
            .filterNot { it in confirmed }
            .mapNotNull { readRollback(player, it) }
    }

    fun clear(
        player: Player,
        refund: PendingBedRefund,
    ) {
        val bytes = BedRefundRecordCodec.encode(refund)
        val data = player.persistentDataContainer
        for (key in listOf(keys.debit(refund.id), keys.due(refund.id))) {
            if (data.has(key)) {
                check(player.hasEvidence(key, bytes)) { "Bed evidence changed before cleanup" }
                data.remove(key)
                check(!data.has(key)) { "Bed evidence cleanup failed" }
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun readRollback(
        player: Player,
        key: NamespacedKey,
    ): PendingBedRefund? =
        try {
            val id = UUID.fromString(key.key.removePrefix(BedRefundPlayerKeys.DUE_PREFIX))
            val bytes = requireNotNull(player.persistentDataContainer.get(key, PersistentDataType.BYTE_ARRAY))
            val refund = BedRefundRecordCodec.decode(id, bytes)
            require(key == keys.due(id) && refund.playerId == player.uniqueId)
            require(player.hasEvidence(keys.debit(id), bytes))
            refund
        } catch (failure: RuntimeException) {
            val message = "Cannot read bed refund recovery record $key for ${player.uniqueId}."
            log.report(Level.WARNING, message, failure)
            null
        }
}

private fun Player.hasEvidence(
    key: NamespacedKey,
    bytes: ByteArray,
): Boolean {
    if (!persistentDataContainer.has(key, PersistentDataType.BYTE_ARRAY)) {
        return false
    }

    return persistentDataContainer.get(key, PersistentDataType.BYTE_ARRAY)?.contentEquals(bytes) == true
}

private fun SavedPlayerEvidence.canSave(
    player: Player,
    keys: BedRefundPlayerKeys,
    id: UUID,
    expected: Map<NamespacedKey, ByteArray>,
): Boolean {
    val receipt = keys.receipt(id)
    val legacy = keys.legacy(id)
    val data = player.persistentDataContainer
    if (data.has(receipt) || data.has(legacy) || failure != null) {
        return false
    }

    // Do not save over an earlier payment or a different debit on disk.
    return (expected.keys + receipt + legacy).all { key ->
        val marker = marker(key)
        when (marker) {
            is SavedMarker.Available -> marker.bytes.contentEquals(expected[key])
            SavedMarker.Missing -> true
            SavedMarker.Unavailable -> absent
        }
    }
}
