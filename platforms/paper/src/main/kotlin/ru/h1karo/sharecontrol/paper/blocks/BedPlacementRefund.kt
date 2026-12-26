// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import java.util.UUID

/** Track the stack before placement listeners run, through dispatch and Paper's subsequent item use. */
internal class BedItemUses {
    private val captures = mutableMapOf<BlockMultiPlaceEvent, BedPlacementRefund>()
    private val interactions = mutableMapOf<UUID, Pair<EquipmentSlot?, ItemStack>>()
    private val itemUses = mutableMapOf<UUID, BedPlacementRefund>()

    fun refund(event: BlockMultiPlaceEvent): BedPlacementRefund? = captures[event]

    fun beforePlacement(event: PlayerInteractEvent) {
        val item = event.item ?: return
        interactions[event.player.uniqueId] = event.hand to item.clone()
    }

    fun captureItem(event: BlockMultiPlaceEvent) {
        val interaction = interactions.remove(event.player.uniqueId)
        BedPlacementRefund.capture(event, interaction)?.let { captures[event] = it }
    }

    fun finishDispatch(event: BlockMultiPlaceEvent) {
        val refund = captures.remove(event) ?: return
        if (!event.isCancelled && event.canBuild() && refund.expectsDebit(event)) {
            itemUses[event.player.uniqueId] = refund
        }
    }

    fun confirmItemUse(playerId: UUID) {
        itemUses.remove(playerId)?.observeItemUse()
    }

    fun forgetIncompleteItemUses() {
        interactions.clear()
        itemUses.clear()
    }
}

/** Paper 26.3 applies the staged debit only if dispatch left the original stack unchanged. */
internal class BedPlacementRefund private constructor(
    private val playerId: UUID,
    private val mainHandSlot: Int?,
    private val liveStack: ItemStack,
    private val initial: ItemStack,
) {
    private val id = UUID.randomUUID()
    private var hand: ItemStack? = null
    private var consumed = false

    fun expectsDebit(event: BlockMultiPlaceEvent): Boolean {
        hand = event.player.inventory.getItem(event.hand)
        return liveStack == initial && hand == initial
    }

    fun observeItemUse() {
        // A copied hand leaves Paper debiting a detached receiver. In-place restocks affect both mirrors.
        consumed = liveStack == hand
    }

    fun enqueueIfConsumed(refunds: BedRefunds): Boolean {
        val item = initial.asOne()
        return !consumed || refunds.enqueue(id, playerId, mainHandSlot, item)
    }

    companion object {
        fun capture(
            event: BlockMultiPlaceEvent,
            interaction: Pair<EquipmentSlot?, ItemStack>?,
        ): BedPlacementRefund? {
            val stack = event.itemInHand
            if (stack.type != Material.WHITE_BED || stack.isEmpty || event.player.gameMode == GameMode.CREATIVE) {
                return null
            }

            val player = event.player
            val slot = if (event.hand == EquipmentSlot.HAND) player.inventory.heldItemSlot else null
            val initial = interaction?.takeIf { it.first == event.hand }?.second ?: stack.clone()
            return BedPlacementRefund(player.uniqueId, slot, stack, initial)
        }
    }
}
