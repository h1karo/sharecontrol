// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund
import java.util.UUID
import java.util.logging.Level

/** The debit record checkpoints with the inventory. Only a separate rollback record makes it payable. */
internal class BedRefundEvidence(
    private val plugin: JavaPlugin,
    private val saves: BedRefundSaves,
) {
    private val debitPrefix = NamespacedKey(plugin, "bed_refund_debit_")
    private val duePrefix = NamespacedKey(plugin, "bed_refund_due_")

    fun recordDebit(
        player: Player,
        refund: PendingBedRefund,
    ) {
        val bytes = BedRefundRecordCodec.encode(refund)
        player.persistentDataContainer.set(debitKey(refund.id), PersistentDataType.BYTE_ARRAY, bytes)
    }

    fun checkpoint(
        player: Player,
        refund: PendingBedRefund,
    ): Boolean {
        val bytes = BedRefundRecordCodec.encode(refund)
        val debit = debitKey(refund.id)
        val due = dueKey(refund.id)
        val data = player.persistentDataContainer
        val conflict = data.has(due) && !player.hasEvidence(due, bytes)
        if (conflict || !player.hasEvidence(debit, bytes)) {
            return false
        }

        data.set(due, PersistentDataType.BYTE_ARRAY, bytes)
        val expected = mapOf(debit to bytes, due to bytes)
        val before = saves.read(player.uniqueId)
        if (!before.containsAll(expected)) {
            player.saveData()
        }

        return saves.read(player.uniqueId).containsAll(expected)
    }

    fun verifySavedDebit(refund: PendingBedRefund): Boolean {
        val key = debitKey(refund.id)
        val bytes = BedRefundRecordCodec.encode(refund)
        return saves.read(refund.playerId).contains(key, bytes)
    }

    fun verifyDebit(
        player: Player,
        refund: PendingBedRefund,
        externalRollback: Boolean,
    ): Boolean {
        val bytes = BedRefundRecordCodec.encode(refund)
        val debit = debitKey(refund.id)
        val due = dueKey(refund.id)
        val data = player.persistentDataContainer
        val legacy = NamespacedKey(plugin, "bed_refund_${refund.id}")
        if (data.has(legacy)) {
            return false
        }

        val externalOnly = externalRollback && !data.has(due)
        val expected = if (externalOnly) mapOf(debit to bytes) else mapOf(debit to bytes, due to bytes)
        val matches = expected.all { (key, value) -> player.hasEvidence(key, value) }
        return if (matches) saves.read(player.uniqueId).containsAll(expected) else false
    }

    fun reconcilePlacements(
        player: Player,
        store: BedRefundStore,
    ) {
        val data = player.persistentDataContainer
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
            val id = UUID.fromString(key.key.removePrefix(debitPrefix.key))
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
                plugin.logger.warning("Unmatched bed debit $id for ${player.uniqueId}. Check the placement outcome.")
            }
        } catch (failure: RuntimeException) {
            plugin.logger.log(Level.WARNING, "Cannot reconcile bed debit $key for ${player.uniqueId}.", failure)
        }
    }

    fun pendingRollbacks(player: Player): List<PendingBedRefund> =
        player.persistentDataContainer.keys
            .filter { it.namespace == duePrefix.namespace && it.key.startsWith(duePrefix.key) }
            .mapNotNull { readRollback(player, it) }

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
            val id = UUID.fromString(key.key.removePrefix(duePrefix.key))
            val bytes = requireNotNull(player.persistentDataContainer.get(key, PersistentDataType.BYTE_ARRAY))
            val refund = BedRefundRecordCodec.decode(id, bytes)
            require(key == dueKey(id) && refund.playerId == player.uniqueId)
            require(player.hasEvidence(debitKey(id), bytes))
            refund
        } catch (failure: RuntimeException) {
            val message = "Cannot read bed refund recovery record $key for ${player.uniqueId}."
            plugin.logger.log(Level.WARNING, message, failure)
            null
        }

    private fun debitKey(id: UUID): NamespacedKey = NamespacedKey(plugin, "bed_refund_debit_$id")

    private fun dueKey(id: UUID): NamespacedKey = NamespacedKey(plugin, "${duePrefix.key}$id")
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
