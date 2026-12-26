// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.paper.storage.profiles.SavedPlayerProfiles
import java.util.UUID
import java.util.logging.Level

/** The debit record checkpoints with the inventory. Only a separate rollback record makes it payable. */
internal class BedRefundEvidence(
    private val plugin: JavaPlugin,
) {
    private val saved = SavedPlayerProfiles(plugin.server.levelDirectory)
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
        if (!saved.containsAll(player.uniqueId, expected)) {
            player.saveData()
        }

        return saved.containsAll(player.uniqueId, expected)
    }

    fun hasSavedDebit(refund: PendingBedRefund): Boolean =
        saved.contains(refund.playerId, debitKey(refund.id), BedRefundRecordCodec.encode(refund))

    fun confirmsDebit(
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
        return matches && saved.containsAll(player.uniqueId, expected)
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
                saved.retireDebit(player, key, bytes)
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

// Keep the world confirmation until the primary player file no longer contains the debit.
private fun SavedPlayerProfiles.retireDebit(
    player: Player,
    key: NamespacedKey,
    bytes: ByteArray,
) {
    val data = player.persistentDataContainer
    data.remove(key)
    var confirmed = false
    try {
        player.saveData()
        confirmed = readMarker(player.uniqueId, key) == SavedPlayerProfiles.SavedMarker.Missing
        check(confirmed) { "Cannot confirm retirement of a completed placement" }
    } finally {
        if (!confirmed && !data.has(key)) {
            data.set(key, PersistentDataType.BYTE_ARRAY, bytes)
        }
    }
}

private fun Player.hasEvidence(
    key: NamespacedKey,
    bytes: ByteArray,
): Boolean =
    persistentDataContainer.has(key, PersistentDataType.BYTE_ARRAY) &&
        persistentDataContainer.get(key, PersistentDataType.BYTE_ARRAY)?.contentEquals(bytes) == true
