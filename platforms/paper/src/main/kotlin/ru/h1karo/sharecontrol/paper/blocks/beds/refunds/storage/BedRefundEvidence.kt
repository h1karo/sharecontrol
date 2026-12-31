// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage

import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.codec.BedRefundRecordCodec
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.storage.BedRefundSaves.Reads
import java.util.UUID
import java.util.logging.Level

/** The debit record checkpoints with the inventory. Only a separate rollback record makes it payable. */
internal class BedRefundEvidence(
    private val plugin: JavaPlugin,
    private val saves: BedRefundSaves,
    private val log: BedRefundLog,
) {
    fun recordDebit(
        player: Player,
        refund: PendingBedRefund,
    ) {
        val bytes = BedRefundRecordCodec.encode(refund)
        player.persistentDataContainer.set(debitKey(refund.id), PersistentDataType.BYTE_ARRAY, bytes)
    }

    fun checkpoint(
        reads: Reads,
        player: Player,
        refund: PendingBedRefund,
    ): Debit {
        val bytes = BedRefundRecordCodec.encode(refund)
        val debit = debitKey(refund.id)
        val due = dueKey(refund.id)
        val data = player.persistentDataContainer
        val conflict = data.has(due) && !player.hasEvidence(due, bytes)
        if (conflict || !player.hasEvidence(debit, bytes)) {
            return Debit.UNVERIFIED
        }

        data.set(due, PersistentDataType.BYTE_ARRAY, bytes)
        val expected = mapOf(debit to bytes, due to bytes)
        val before = reads.readAndCollectFailure(player.uniqueId)
        if (!before.containsAll(expected)) {
            player.saveData()
        }

        val saved = reads.readAndCollectFailure(player.uniqueId)
        return Debit.from(saved.containsAll(expected))
    }

    fun inspectSavedDebit(
        reads: Reads,
        refund: PendingBedRefund,
    ): Debit {
        val key = debitKey(refund.id)
        val bytes = BedRefundRecordCodec.encode(refund)
        val saved = reads.readAndCollectFailure(refund.playerId)
        return Debit.from(saved.contains(key, bytes))
    }

    fun inspectDebit(
        reads: Reads,
        player: Player,
        refund: PendingBedRefund,
        externalRollback: Boolean,
    ): Debit {
        val bytes = BedRefundRecordCodec.encode(refund)
        val debit = debitKey(refund.id)
        val due = dueKey(refund.id)
        val data = player.persistentDataContainer
        val legacy = NamespacedKey(plugin, "bed_refund_${refund.id}")
        if (data.has(legacy)) {
            return Debit.UNVERIFIED
        }

        val externalOnly = externalRollback && !data.has(due)
        val expected = if (externalOnly) mapOf(debit to bytes) else mapOf(debit to bytes, due to bytes)
        val matches = expected.all { (key, value) -> player.hasEvidence(key, value) }
        return if (matches) {
            val saved = reads.readAndCollectFailure(player.uniqueId)
            Debit.from(saved.containsAll(expected))
        } else {
            Debit.UNVERIFIED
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
        val debitPrefix = NamespacedKey(plugin, DEBIT_PREFIX)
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
            val id = UUID.fromString(key.key.removePrefix(DEBIT_PREFIX))
            val data = player.persistentDataContainer
            val bytes = requireNotNull(data.get(key, PersistentDataType.BYTE_ARRAY))
            val debit = BedRefundRecordCodec.decode(id, bytes)
            require(key == debitKey(id) && debit.playerId == player.uniqueId)
            if (data.has(dueKey(id)) || store.hasRollback(id)) {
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

    fun readPendingRollbacks(player: Player): List<PendingBedRefund> {
        val duePrefix = NamespacedKey(plugin, DUE_PREFIX)
        return player.persistentDataContainer.keys
            .filter { it.namespace == duePrefix.namespace && it.key.startsWith(duePrefix.key) }
            .mapNotNull { readRollback(player, it) }
    }

    fun clear(
        player: Player,
        id: UUID,
    ) {
        player.persistentDataContainer.remove(debitKey(id))
        player.persistentDataContainer.remove(dueKey(id))
    }

    @Suppress("TooGenericExceptionCaught")
    private fun readRollback(
        player: Player,
        key: NamespacedKey,
    ): PendingBedRefund? =
        try {
            val id = UUID.fromString(key.key.removePrefix(DUE_PREFIX))
            val bytes = requireNotNull(player.persistentDataContainer.get(key, PersistentDataType.BYTE_ARRAY))
            val refund = BedRefundRecordCodec.decode(id, bytes)
            require(key == dueKey(id) && refund.playerId == player.uniqueId)
            require(player.hasEvidence(debitKey(id), bytes))
            refund
        } catch (failure: RuntimeException) {
            val message = "Cannot read bed refund recovery record $key for ${player.uniqueId}."
            log.report(Level.WARNING, message, failure)
            null
        }

    private fun debitKey(id: UUID): NamespacedKey = NamespacedKey(plugin, "$DEBIT_PREFIX$id")

    private fun dueKey(id: UUID): NamespacedKey = NamespacedKey(plugin, "$DUE_PREFIX$id")

    private companion object {
        const val DEBIT_PREFIX = "bed_refund_debit_"
        const val DUE_PREFIX = "bed_refund_due_"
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
