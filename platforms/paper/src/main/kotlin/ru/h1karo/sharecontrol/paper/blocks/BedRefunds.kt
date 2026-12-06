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
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin
import java.util.UUID

/** Delivers bed compensation on the server thread independently of the block reservation. */
internal class BedRefunds(
    private val plugin: JavaPlugin,
) : Listener {
    private val store = BedRefundStore(plugin.dataFolder.toPath().resolve("bed-refunds"), plugin.logger)
    private val pending = store.load().associateByTo(mutableMapOf(), PendingBedRefund::id)
    private val delivering = mutableSetOf<UUID>()

    /** A true result transfers the refund to durable storage even if delivery is blocked. */
    fun enqueue(
        id: UUID,
        player: Player,
        mainHandSlot: Int?,
        item: ItemStack,
    ): Boolean {
        if (id in pending) {
            return true
        }

        val refund = PendingBedRefund(id, player.uniqueId, mainHandSlot, item)
        val saved = store.write(refund)
        if (saved) {
            pending[id] = refund
            deliver(refund, player, allowDrop = true)
        }

        return saved
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) {
        val player = event.player
        val refunds = pending.values.filter { it.playerId == player.uniqueId }
        for (refund in refunds) {
            deliver(refund, player, allowDrop = true)
        }
    }

    @EventHandler
    fun onTickEnd(event: ServerTickEndEvent) {
        if (event.tickNumber % RETRY_INTERVAL != 0 || pending.isEmpty()) {
            return
        }

        for (refund in pending.values.toList()) {
            val player = plugin.server.getPlayer(refund.playerId) ?: continue
            deliver(refund, player, allowDrop = false)
        }
    }

    private fun deliver(
        refund: PendingBedRefund,
        player: Player,
        allowDrop: Boolean,
    ) {
        if (!delivering.add(refund.id)) {
            return
        }

        try {
            val receipt = NamespacedKey(plugin, "bed_refund_${refund.id}")
            val records = player.persistentDataContainer
            if (records.has(receipt) || giveItem(refund, player, allowDrop)) {
                if (store.remove(refund.id)) {
                    pending.remove(refund.id)
                    records.remove(receipt)
                } else {
                    // Keep the receipt with the inventory if removal of the queue record failed.
                    records.set(receipt, PersistentDataType.BYTE, 1)
                    player.saveData()
                }
            }
        } finally {
            delivering.remove(refund.id)
        }
    }

    private fun giveItem(
        refund: PendingBedRefund,
        player: Player,
        allowDrop: Boolean,
    ): Boolean {
        val inventory = player.inventory
        val slot = refund.mainHandSlot
        val held = if (slot == null) inventory.itemInOffHand else inventory.getItem(slot)
        if (held?.isEmpty != false) {
            if (slot == null) {
                inventory.setItemInOffHand(refund.item.clone())
            } else {
                inventory.setItem(slot, refund.item.clone())
            }

            return true
        }

        val added = inventory.addItem(refund.item.clone()).isEmpty()
        return if (!added && allowDrop) {
            val dropped =
                player.world.dropItem(player.location, refund.item.clone()) { drop ->
                    drop.owner = player.uniqueId
                }
            dropped.isValid
        } else {
            added
        }
    }

    private companion object {
        const val RETRY_INTERVAL = 20
    }
}
