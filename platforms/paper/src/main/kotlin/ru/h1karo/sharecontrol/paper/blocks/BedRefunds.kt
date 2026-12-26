// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.destroystokyo.paper.event.server.ServerTickEndEvent
import org.bukkit.NamespacedKey
import org.bukkit.entity.Entity
import org.bukkit.entity.Item
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.entity.ItemMergeEvent
import org.bukkit.event.inventory.InventoryPickupItemEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.ItemData
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.paper.event.profiles.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.event.profiles.profileMode
import ru.h1karo.sharecontrol.paper.storage.profiles.SavedPlayerProfiles
import ru.h1karo.sharecontrol.paper.storage.profiles.SavedPlayerProfiles.SavedMarker
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.logging.Level

/** Owns bed refunds on the server thread independently of the block reservation. */
@Suppress("TooManyFunctions")
internal class BedRefunds(
    private val plugin: JavaPlugin,
    private val profiles: ProfileAccess,
    private val actions: ProfileActionGuard,
) : Listener {
    private val store = BedRefundStore(plugin.dataFolder.toPath().resolve("bed-refunds"), plugin.logger)
    private val pending = store.load().associateByTo(mutableMapOf(), PendingBedRefund::id)
    private val delivery = BedRefundDelivery(plugin)
    private val delivering = mutableSetOf<UUID>()
    private val reported = mutableSetOf<UUID>()
    private val projections = mutableMapOf<UUID, Item>()
    private val debtKey = NamespacedKey(plugin, "bed_refund_debt")
    private val ownerKey = NamespacedKey(plugin, "bed_refund_owner")
    private val modeKey = NamespacedKey(plugin, "bed_refund_mode")
    private var closed = false

    /** A true result transfers the refund to durable storage even if delivery is blocked. */
    fun enqueue(
        id: UUID,
        playerId: UUID,
        mainHandSlot: Int?,
        item: ItemStack,
        mode: PlayerMode?,
    ): Boolean {
        val refund = encode(id, playerId, mainHandSlot, item, mode) ?: return false
        val existing = pending[id]
        return if (existing != null) existing == refund else publish(refund)
    }

    private fun publish(refund: PendingBedRefund): Boolean {
        if (!store.write(refund)) {
            return false
        }

        pending[refund.id] = refund
        if (refund.mode == null) {
            plugin.logger.warning(
                "Bed refund ${refund.id} for ${refund.playerId} has no confirmed debit profile and requires recovery.",
            )
        } else {
            deliver(refund, allowProjection = true)
        }

        return true
    }

    fun close() {
        closed = true
        for (id in projections.keys.toList()) {
            discardProjection(id)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) {
        val refunds = pending.values.filter { it.playerId == event.player.uniqueId }
        for (refund in refunds) {
            deliver(refund, allowProjection = true)
        }
    }

    @EventHandler
    fun onTickEnd(event: ServerTickEndEvent) {
        for ((id, item) in projections.toMap()) {
            val player = pending[id]?.let(::recipient)
            if (!item.isValid || player?.world != item.world) {
                discardProjection(id)
            }
        }

        if (event.tickNumber % RETRY_INTERVAL == 0) {
            for (refund in pending.values.toList()) {
                deliver(refund, allowProjection = false)
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onPickup(event: EntityPickupItemEvent) {
        if (!isProjection(event.item)) {
            return
        }

        val allowed = !event.isCancelled
        event.isCancelled = true
        if (allowed) {
            collectProjection(event.item, event.entity)
        }
    }

    private fun collectProjection(
        item: Item,
        entity: Entity,
    ) {
        val refund =
            item.persistentDataContainer
                .get(debtKey, PersistentDataType.STRING)
                ?.let(::parseId)
                ?.let(pending::get) ?: return
        val player = recipient(refund) ?: return
        if (projections[refund.id] == item && player === entity && player.world == item.world) {
            deliver(refund, allowProjection = false)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onInventoryPickup(event: InventoryPickupItemEvent) {
        if (isProjection(event.item)) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onMerge(event: ItemMergeEvent) {
        if (isProjection(event.entity) || isProjection(event.target)) {
            event.isCancelled = true
        }
    }

    private fun recipient(refund: PendingBedRefund): Player? {
        val mode = refund.mode?.takeUnless { closed } ?: return null

        val state = profiles.state(refund.playerId)
        val ready = state.usableProfile && !state.pendingOrQuarantined && state.activeMode == mode
        return plugin.server.getPlayer(refund.playerId)?.takeIf { player ->
            val connectedProfile = player.isConnected && !player.isDead && player.gameMode.profileMode() == mode
            ready && connectedProfile && !actions.blocks(player)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun deliver(
        refund: PendingBedRefund,
        allowProjection: Boolean,
    ) {
        if (!delivering.add(refund.id)) {
            return
        }

        try {
            val player = recipient(refund) ?: return
            when (delivery.attempt(refund, player, allowProjection)) {
                DeliveryResult.CONFIRMED -> {
                    complete(refund, player)
                }

                DeliveryResult.FULL -> {
                    if (allowProjection) {
                        showProjection(refund, player)
                    }
                }

                DeliveryResult.DEFERRED -> {
                    discardProjection(refund.id)
                }
            }
        } catch (failure: RuntimeException) {
            discardProjection(refund.id)
            if (reported.add(refund.id)) {
                plugin.logger.log(Level.SEVERE, "Cannot deliver bed refund ${refund.id}.", failure)
            }
        } finally {
            delivering.remove(refund.id)
        }
    }

    private fun complete(
        refund: PendingBedRefund,
        player: Player,
    ) {
        discardProjection(refund.id)
        if (store.remove(refund)) {
            pending.remove(refund.id)
            reported.remove(refund.id)
            delivery.complete(refund.id, player)
        }
    }

    private fun showProjection(
        refund: PendingBedRefund,
        player: Player,
    ) {
        if (projections[refund.id]?.isValid == true) {
            return
        }

        val mode = requireNotNull(refund.mode)
        val item =
            player.world.dropItem(player.location, refund.decodeItem()) { drop ->
                drop.isPersistent = false
                // Paper fires pickup events before testing the native owner. Only our delivery can credit the debt.
                drop.owner = drop.uniqueId
                drop.setCanMobPickup(false)
                val data = drop.persistentDataContainer
                data.set(debtKey, PersistentDataType.STRING, refund.id.toString())
                data.set(ownerKey, PersistentDataType.STRING, refund.playerId.toString())
                data.set(modeKey, PersistentDataType.INTEGER, bedRefundModeCode(mode))
                projections[refund.id] = drop
            }
        if (!item.isValid || recipient(refund) !== player || item.world != player.world) {
            projections.remove(refund.id)
            item.remove()
        }
    }

    private fun isProjection(item: Item): Boolean = item.persistentDataContainer.has(debtKey)

    private fun discardProjection(id: UUID) {
        projections.remove(id)?.remove()
    }

    @Suppress("TooGenericExceptionCaught")
    private fun encode(
        id: UUID,
        playerId: UUID,
        mainHandSlot: Int?,
        item: ItemStack,
        mode: PlayerMode?,
    ): PendingBedRefund? =
        try {
            require(!item.isEmpty && item.amount == 1) { "Expected one consumed item" }
            val owner = mode.takeUnless { it == PlayerMode.SPECTATOR }
            PendingBedRefund(id, playerId, mainHandSlot, owner, ItemData(item.serializeAsBytes()))
        } catch (failure: RuntimeException) {
            plugin.logger.log(Level.SEVERE, "Cannot encode bed refund $id.", failure)
            null
        }

    private companion object {
        const val RETRY_INTERVAL = 20
    }
}

private enum class DeliveryResult {
    CONFIRMED,
    FULL,
    DEFERRED,
}

private class BedRefundDelivery(
    private val plugin: JavaPlugin,
) {
    private val saved = SavedPlayerProfiles(plugin.server.levelDirectory)
    private val decoded = mutableMapOf<UUID, ItemStack>()
    private val rollbacks = mutableMapOf<UUID, Rollback>()
    private val interruptedRollbacks = mutableSetOf<UUID>()

    fun attempt(
        refund: PendingBedRefund,
        player: Player,
        allowProjection: Boolean,
    ): DeliveryResult {
        val key = receiptKey(refund.id)
        return when {
            refund.id in interruptedRollbacks -> DeliveryResult.DEFERRED

            // A confirmed player save can precede a failed debt deletion or a restart.
            player.persistentDataContainer.has(key) -> reconcileReceipt(refund, player, key)

            else -> attemptNewCredit(refund, player, key, allowProjection)
        }
    }

    private fun attemptNewCredit(
        refund: PendingBedRefund,
        player: Player,
        key: NamespacedKey,
        allowProjection: Boolean,
    ): DeliveryResult {
        val item = decoded.getOrPut(refund.id, refund::decodeItem)
        val credit = findCredit(refund.mainHandSlot, player.inventory, item)
        return when {
            credit == null && !allowProjection -> DeliveryResult.FULL
            !canGrant(refund, player, key) -> DeliveryResult.DEFERRED
            credit != null -> grant(refund, player, key, credit)
            else -> DeliveryResult.FULL
        }
    }

    fun complete(
        id: UUID,
        player: Player,
    ) {
        decoded.remove(id)
        rollbacks.remove(id)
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
            when (val marker = saved.readMarker(refund.playerId, key)) {
                is SavedMarker.Available -> {
                    marker.bytes.contentEquals(receipt)
                }

                SavedMarker.Missing -> {
                    player.saveData()
                    saved.contains(refund.playerId, key, receipt)
                }

                SavedMarker.Unavailable -> {
                    false
                }
            }
        return if (confirmed) DeliveryResult.CONFIRMED else DeliveryResult.DEFERRED
    }

    private fun canGrant(
        refund: PendingBedRefund,
        player: Player,
        key: NamespacedKey,
    ): Boolean =
        when (val marker = saved.readMarker(refund.playerId, key)) {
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
        val reverted = saved.readMarker(refund.playerId, key) == SavedMarker.Missing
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
            confirmed = saved.contains(refund.playerId, key, receipt)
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

    return findStorageCredit(inventory, item)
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

private fun parseId(text: String): UUID? =
    try {
        UUID.fromString(text)
    } catch (_: IllegalArgumentException) {
        null
    }
