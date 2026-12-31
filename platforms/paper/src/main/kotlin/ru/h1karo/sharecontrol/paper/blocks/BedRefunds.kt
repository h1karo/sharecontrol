// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.destroystokyo.paper.event.server.ServerTickEndEvent
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.PendingBedRefund
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.SaveBedRefund
import ru.h1karo.sharecontrol.paper.context.playerMode
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.storage.profiles.PlayerFiles
import ru.h1karo.sharecontrol.paper.storage.profiles.PlayerStorageDiagnostics
import ru.h1karo.sharecontrol.paper.storage.profiles.SavedPlayerEvidence.SavedMarker
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.logging.Level

/** Owns bed refunds on the server thread independently of the block reservation. */
internal class BedRefunds private constructor(
    private val plugin: JavaPlugin,
    private val profiles: ProfileAccess,
    private val actions: ProfileActionGuard,
    private val findPlayer: (UUID) -> Player?,
    private val store: BedRefundStore,
    records: List<PendingBedRefund>,
) : Listener,
    SaveBedRefund {
    // An offline rollback may follow the quit save. Never rewrite a disconnected player.
    private val external = records.associateByTo(mutableMapOf(), PendingBedRefund::id)
    private val pending = external.toMutableMap()
    private val files = PlayerFiles { plugin.server.levelDirectory }
    private val diagnostics = PlayerStorageDiagnostics { plugin.logger }
    private val saves = BedRefundSaves(files, diagnostics)
    private val evidence = BedRefundEvidence(plugin, saves)
    private val delivery = BedRefundDelivery(plugin, evidence, saves)
    private val delivering = mutableSetOf<UUID>()
    private val checkpointRetries = mutableSetOf<UUID>()
    private val reported = mutableSetOf<UUID>()
    private val suspended = mutableSetOf<UUID>()
    private var closed = false

    private fun verifySavedDebits() {
        val unverified = mutableListOf<PendingBedRefund>()
        for (refund in external.values) {
            if (!evidence.verifySavedDebit(refund)) {
                unverified += refund
            }
        }

        unverified.forEach { defer(it) }
    }

    @Suppress("TooGenericExceptionCaught")
    @Throws(SaveBedRefund.DebitFailure::class)
    override fun record(
        player: Player,
        refund: PendingBedRefund,
    ) {
        try {
            evidence.recordDebit(player, refund)
        } catch (failure: RuntimeException) {
            val message = "Cannot record bed debit ${refund.id} for ${refund.playerId}. Check placement."
            plugin.logger.log(Level.SEVERE, message, failure)
            throw SaveBedRefund.DebitFailure(failure)
        }
    }

    override fun committed(refund: PendingBedRefund) {
        val player = findPlayer(refund.playerId)
        if (player != null && player.isConnected) {
            evidence.clear(player, refund.id)
        } else {
            store.recordPlacement(refund)
        }
    }

    @Throws(SaveBedRefund.Conflict::class)
    override fun enqueue(refund: PendingBedRefund) {
        val existing = pending[refund.id]
        val accepted = if (existing != null) existing == refund else saves.withDeferredDiagnostics { publish(refund) }
        if (!accepted) {
            throw SaveBedRefund.Conflict()
        }
    }

    private fun publish(refund: PendingBedRefund): Boolean {
        val player = findPlayer(refund.playerId)
        val online = player != null && player.isConnected
        if (!online || !evidence.checkpoint(player, refund)) {
            if (!store.write(refund)) {
                return false
            }

            external[refund.id] = refund
            if (online) {
                checkpointRetries.add(refund.id)
                defer(refund)
            } else if (!evidence.verifySavedDebit(refund)) {
                defer(refund)
            }
        }

        pending[refund.id] = refund
        if (refund.mode == null) {
            plugin.logger.warning("Bed refund ${refund.id} for ${refund.playerId} requires manual recovery.")
        } else if (refund.id !in external) {
            deliver(refund)
        }

        return true
    }

    fun close() {
        closed = true
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) {
        saves.withDeferredDiagnostics {
            val player = event.player
            evidence.reconcilePlacements(player, store)
            for (refund in evidence.pendingRollbacks(player)) {
                pending.putIfAbsent(refund.id, refund)
            }

            for (refund in pending.values.filter { it.playerId == player.uniqueId }) {
                checkpointRetries.remove(refund.id)
                suspended.remove(refund.id)
                reported.remove(refund.id)

                // Check once even if the player cannot receive items or has no storage space.
                val externalRollback = refund.id in external
                if (refund.mode == null || !evidence.verifyDebit(player, refund, externalRollback)) {
                    defer(refund)
                } else {
                    deliver(refund)
                }
            }
        }
    }

    @EventHandler
    fun onTickEnd(event: ServerTickEndEvent) {
        if (event.tickNumber % RETRY_INTERVAL == 0) {
            saves.withDeferredDiagnostics {
                for (refund in pending.values.toList()) {
                    deliver(refund)
                }
            }
        }
    }

    private fun recipient(refund: PendingBedRefund): Player? {
        val mode = refund.mode?.takeUnless { closed } ?: return null

        val state = profiles.state(refund.playerId)
        val ready = state.readyFor(mode)
        return findPlayer(refund.playerId)?.takeIf { player ->
            val connectedProfile = player.isConnected && !player.isDead && player.gameMode.playerMode() == mode
            ready && connectedProfile && !actions.blocks(player)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun deliver(refund: PendingBedRefund) {
        if (refund.id in suspended || !delivering.add(refund.id)) {
            return
        }

        try {
            val player = recipient(refund) ?: return
            val saved = !checkpointRetries.remove(refund.id) || evidence.checkpoint(player, refund)
            val offlineRollback = refund.id in external
            val result =
                if (saved && store.permitsCredit(refund, offlineRollback)) {
                    delivery.attempt(refund, player, offlineRollback)
                } else {
                    DeliveryResult.DEFERRED
                }
            val confirmed = result == DeliveryResult.CONFIRMED
            if (confirmed && (!offlineRollback || store.remove(refund))) {
                external.remove(refund.id)
                pending.remove(refund.id)
                reported.remove(refund.id)
                delivery.complete(refund.id, player)
            } else if (result != DeliveryResult.FULL) {
                defer(refund)
            }
        } catch (failure: RuntimeException) {
            defer(refund, failure)
        } finally {
            delivering.remove(refund.id)
        }
    }

    private fun defer(
        refund: PendingBedRefund,
        failure: RuntimeException? = null,
    ) {
        if (reported.add(refund.id)) {
            val message = "Unverified bed refund ${refund.id} for ${refund.playerId}. Check world and player saves."
            plugin.logger.log(Level.WARNING, message, failure)
        } else {
            // Permit one retry for a transient save error, then wait for the next login.
            suspended.add(refund.id)
        }
    }

    companion object {
        private const val RETRY_INTERVAL = 20

        /** Load the primary world's rollback records and check their player saves before attaching listeners. */
        fun load(
            plugin: JavaPlugin,
            profiles: ProfileAccess,
            actions: ProfileActionGuard,
            findPlayer: (UUID) -> Player?,
        ): BedRefunds {
            val primary = requireNotNull(plugin.server.getWorld(NamespacedKey.minecraft("overworld")))
            val store = BedRefundStore(primary.persistentDataContainer, plugin.logger)
            val refunds = BedRefunds(plugin, profiles, actions, findPlayer, store, store.load())
            refunds.saves.withDeferredDiagnostics { refunds.verifySavedDebits() }
            return refunds
        }
    }
}

private enum class DeliveryResult {
    CONFIRMED,
    FULL,
    DEFERRED,
}

private class BedRefundDelivery(
    private val plugin: JavaPlugin,
    private val evidence: BedRefundEvidence,
    private val saves: BedRefundSaves,
) {
    private val decoded = mutableMapOf<UUID, ItemStack>()
    private val rollbacks = mutableMapOf<UUID, Rollback>()
    private val interruptedRollbacks = mutableSetOf<UUID>()

    fun attempt(
        refund: PendingBedRefund,
        player: Player,
        offlineRollback: Boolean,
    ): DeliveryResult {
        val key = receiptKey(refund.id)
        return when {
            refund.id in interruptedRollbacks -> {
                DeliveryResult.DEFERRED
            }

            // A confirmed player save can precede a failed debt deletion or a restart.
            player.persistentDataContainer.has(key) -> {
                if (evidence.verifyDebit(player, refund, offlineRollback)) {
                    reconcileReceipt(refund, player, key)
                } else {
                    DeliveryResult.DEFERRED
                }
            }

            else -> {
                attemptNewCredit(refund, player, key, offlineRollback)
            }
        }
    }

    private fun attemptNewCredit(
        refund: PendingBedRefund,
        player: Player,
        key: NamespacedKey,
        offlineRollback: Boolean,
    ): DeliveryResult {
        val item = decoded.getOrPut(refund.id, refund::decodeItem)
        val credit = findCredit(refund.mainHandSlot, player.inventory, item)
        return when {
            credit == null -> DeliveryResult.FULL
            !evidence.verifyDebit(player, refund, offlineRollback) -> DeliveryResult.DEFERRED
            !prepareGrant(refund, player, key) -> DeliveryResult.DEFERRED
            else -> grant(refund, player, key, credit)
        }
    }

    fun complete(
        id: UUID,
        player: Player,
    ) {
        decoded.remove(id)
        rollbacks.remove(id)
        evidence.clear(player, id)
        player.persistentDataContainer.remove(receiptKey(id))
    }

    private fun reconcileReceipt(
        refund: PendingBedRefund,
        player: Player,
        key: NamespacedKey,
    ): DeliveryResult {
        val receipt = player.persistentDataContainer.get(key, PersistentDataType.BYTE_ARRAY)
        if (receipt == null || !isReceipt(refund, receipt)) {
            return DeliveryResult.DEFERRED
        }

        val confirmed =
            when (val marker = saves.read(refund.playerId).marker(key)) {
                is SavedMarker.Available -> {
                    marker.bytes.contentEquals(receipt)
                }

                SavedMarker.Missing -> {
                    player.saveData()
                    saves.read(refund.playerId).contains(key, receipt)
                }

                SavedMarker.Unavailable -> {
                    false
                }
            }
        return if (confirmed) DeliveryResult.CONFIRMED else DeliveryResult.DEFERRED
    }

    private fun prepareGrant(
        refund: PendingBedRefund,
        player: Player,
        key: NamespacedKey,
    ): Boolean =
        when (val marker = saves.read(refund.playerId).marker(key)) {
            SavedMarker.Missing -> {
                rollbacks.remove(refund.id)
                true
            }

            is SavedMarker.Available -> {
                resumeRolledBackGrant(refund, player, key, marker.bytes)
            }

            SavedMarker.Unavailable -> {
                false
            }
        }

    private fun resumeRolledBackGrant(
        refund: PendingBedRefund,
        player: Player,
        key: NamespacedKey,
        savedReceipt: ByteArray,
    ): Boolean {
        val rollback = rollbacks[refund.id]
        if (rollback == null || rollback.player.get() !== player || !savedReceipt.contentEquals(rollback.receipt)) {
            return false
        }

        // A save may have succeeded before confirmation failed. Persist the rollback before regranting.
        player.saveData()
        val reverted = saves.read(refund.playerId).marker(key) == SavedMarker.Missing
        if (reverted) {
            rollbacks.remove(refund.id)
        }

        return reverted
    }

    private fun grant(
        refund: PendingBedRefund,
        player: Player,
        key: NamespacedKey,
        credit: SlotCredit,
    ): DeliveryResult {
        val receipt = byteArrayOf(RECEIPT_VERSION, bedRefundModeCode(refund.mode).toByte(), credit.slot.toByte())
        val records = player.persistentDataContainer
        var confirmed = false
        try {
            records.set(key, PersistentDataType.BYTE_ARRAY, receipt)
            player.inventory.setRefundSlot(credit.slot, credit.after)
            player.saveData()
            confirmed = saves.read(refund.playerId).contains(key, receipt)
        } finally {
            if (!confirmed) {
                // Suspend retries until both the original slot and marker state are restored.
                interruptedRollbacks.add(refund.id)
                player.inventory.setRefundSlot(credit.slot, credit.before)
                records.remove(key)
                rollbacks[refund.id] = Rollback(WeakReference(player), receipt)
                interruptedRollbacks.remove(refund.id)
            }
        }

        return if (confirmed) DeliveryResult.CONFIRMED else DeliveryResult.DEFERRED
    }

    private fun receiptKey(id: UUID): NamespacedKey = NamespacedKey(plugin, "bed_refund_receipt_$id")

    private class Rollback(
        val player: WeakReference<Player>,
        val receipt: ByteArray,
    )
}

private class SlotCredit(
    val slot: Int,
    val before: ItemStack?,
    val after: ItemStack,
)

private fun findCredit(
    mainHandSlot: Int?,
    inventory: PlayerInventory,
    item: ItemStack,
): SlotCredit? {
    val preferred = mainHandSlot ?: OFF_HAND
    val held = if (preferred == OFF_HAND) inventory.itemInOffHand else inventory.getItem(preferred)
    if (held?.isEmpty != false) {
        return SlotCredit(preferred, held?.clone(), item.clone())
    }

    val limit = minOf(item.maxStackSize, inventory.maxStackSize)
    return if (held.amount < limit && held.isSimilar(item)) {
        SlotCredit(preferred, held.clone(), held.clone().also { it.amount += 1 })
    } else {
        findStorageCredit(inventory, item)
    }
}

private fun findStorageCredit(
    inventory: PlayerInventory,
    item: ItemStack,
): SlotCredit? {
    val storage = inventory.storageContents
    val limit = minOf(item.maxStackSize, inventory.maxStackSize)
    val partial = storage.indexOfFirst { it != null && it.amount < limit && it.isSimilar(item) }
    if (partial >= 0) {
        val before = requireNotNull(storage[partial]).clone()
        val after = before.clone().also { it.amount += 1 }
        return SlotCredit(partial, before, after)
    }

    val empty = storage.indexOfFirst { it?.isEmpty != false }
    return if (empty >= 0) SlotCredit(empty, storage[empty]?.clone(), item.clone()) else null
}

private fun PlayerInventory.setRefundSlot(
    slot: Int,
    item: ItemStack?,
) {
    if (slot == OFF_HAND) {
        setItemInOffHand(item)
    } else {
        setItem(slot, item)
    }
}

private const val OFF_HAND = -1
private const val LAST_STORAGE_SLOT = 35
private const val RECEIPT_SIZE = 3
private const val RECEIPT_VERSION: Byte = 1

private fun isReceipt(
    refund: PendingBedRefund,
    receipt: ByteArray,
): Boolean {
    if (receipt.size != RECEIPT_SIZE || receipt[0] != RECEIPT_VERSION) {
        return false
    }

    return receipt[1].toInt() == bedRefundModeCode(refund.mode) && receipt.last().toInt() in OFF_HAND..LAST_STORAGE_SLOT
}
