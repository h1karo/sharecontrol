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

/** Paper creates distinct Bukkit mirrors even for the same stack. Compare the backing objects by identity. */
private object PaperStackIdentity {
    private val unwrap =
        Class
            .forName("org.bukkit.craftbukkit.inventory.CraftItemStack")
            .getMethod("unwrap", ItemStack::class.java)

    fun same(
        first: ItemStack,
        second: ItemStack,
    ): Boolean = unwrap.invoke(null, first) === unwrap.invoke(null, second)
}

/** Paper calls useOn on the receiver, but UseOnContext takes the slot after interaction. */
internal class BedInteraction(
    val hand: EquipmentSlot,
    val receiver: ItemStack,
    val initial: ItemStack,
    val detached: Boolean,
)

/** Track the stack before placement listeners run, through dispatch and Paper's subsequent item use. */
internal class BedItemUses(
    private val refunds: BedRefunds,
) {
    // Resolve the Paper bridge during listener setup, before accepting any placement.
    private val identity = PaperStackIdentity
    private val captures = mutableMapOf<BlockMultiPlaceEvent, BedPlacementRefund>()
    private val interactions = mutableMapOf<UUID, BedInteraction>()
    private val itemUses = mutableMapOf<UUID, BedPlacementRefund>()
    private val cancelled = mutableSetOf<BedPlacementRefund>()

    fun refund(event: BlockMultiPlaceEvent): BedPlacementRefund? = captures[event]

    fun beforePlacement(event: PlayerInteractEvent) {
        val item = event.item ?: return
        val hand = event.hand ?: return
        val context = event.player.inventory.getItem(hand)
        interactions[event.player.uniqueId] = BedInteraction(hand, item, context.clone(), !identity.same(item, context))
    }

    fun captureItem(event: BlockMultiPlaceEvent) {
        val interaction = interactions.remove(event.player.uniqueId)
        BedPlacementRefund.capture(event, interaction)?.let { captures[event] = it }
    }

    fun finishDispatch(event: BlockMultiPlaceEvent) {
        val refund = captures.remove(event) ?: return
        if (event.isCancelled || !event.canBuild()) {
            // A veto rolls back the receiver, but cannot undo consumption from a detached context stack.
            if (!refund.enqueueIfConsumed(refunds)) {
                cancelled += refund
            }
        } else if (refund.expectsDebit(event)) {
            itemUses[event.player.uniqueId] = refund
        }
    }

    fun confirmItemUse(playerId: UUID) {
        itemUses.remove(playerId)?.observeItemUse()
    }

    fun finishTick() {
        interactions.clear()
        itemUses.clear()
        cancelled.removeAll { it.enqueueIfConsumed(refunds) }
    }
}

/** Paper 26.3 applies the staged debit only if dispatch left the original stack unchanged. */
internal class BedPlacementRefund private constructor(
    private val playerId: UUID,
    private val mainHandSlot: Int?,
    private val liveStack: ItemStack,
    private val initial: ItemStack,
    private val earlyDebit: Boolean,
) {
    private val id = UUID.randomUUID()
    private var consumed = earlyDebit

    fun expectsDebit(event: BlockMultiPlaceEvent): Boolean {
        val hand = event.player.inventory.getItem(event.hand)
        return earlyDebit || (liveStack == initial && PaperStackIdentity.same(liveStack, hand))
    }

    fun observeItemUse() {
        // Physics can change the count again between the debit and USE_ITEM.
        consumed = true
    }

    fun enqueueIfConsumed(refunds: BedRefunds): Boolean {
        val item = initial.asOne()
        return !consumed || refunds.enqueue(id, playerId, mainHandSlot, item)
    }

    companion object {
        fun capture(
            event: BlockMultiPlaceEvent,
            interaction: BedInteraction?,
        ): BedPlacementRefund? {
            val stack = event.itemInHand
            val use =
                interaction?.takeIf { it.hand == event.hand }
                    ?: BedInteraction(event.hand, stack, stack.clone(), false)
            val initial = use.initial
            if (initial.type != Material.WHITE_BED || initial.isEmpty || event.player.gameMode == GameMode.CREATIVE) {
                return null
            }

            val player = event.player
            val slot = if (event.hand == EquipmentSlot.HAND) player.inventory.heldItemSlot else null
            return BedPlacementRefund(player.uniqueId, slot, use.receiver, initial, use.detached)
        }
    }
}
