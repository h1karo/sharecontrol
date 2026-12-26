// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.Event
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
    val mode: GameMode,
    val hand: EquipmentSlot,
    mainHandSlot: Int?,
    val receiver: ItemStack,
    private val context: ItemStack,
    detached: Boolean,
) {
    private val atInteraction = receiver.clone()
    private var atBuild = atInteraction
    private var buildSlot = mainHandSlot
    private var alternate: AlternateSlot? = null
    var mainHandSlot = mainHandSlot
        private set
    private var candidate = context
    var detached = detached
        private set
    val beforeUse: ItemStack
        get() =
            when (receiver) {
                atInteraction -> atInteraction
                debitItem -> debitItem
                else -> atBuild
            }
    var debitMode = mode
        private set
    var debitItem = context.clone()
        private set

    fun observeBuild(player: Player) {
        // Paper saved this receiver before any buildability callbacks. The observation
        // alone cannot establish that the stack currently in hand will be charged.
        atBuild = receiver.clone()
        if (hand == EquipmentSlot.HAND) {
            buildSlot = player.inventory.heldItemSlot
        }
    }

    fun beforeConsumption(player: Player) {
        debitMode = player.gameMode
        val inventory = player.inventory
        val original = mainHandSlot
        candidate = if (original == null) inventory.itemInOffHand else inventory.getItem(original) ?: ItemStack.empty()
        alternate = buildSlot?.takeIf { it != original }?.let { AlternateSlot(it, inventory.getItem(it)) }
        detached = !PaperStackIdentity.same(receiver, candidate)
        debitItem = candidate.clone()
    }

    fun resolveSlot() {
        val other = alternate ?: return
        if (other.live.amount < other.before.amount) {
            mainHandSlot = other.slot
            candidate = other.live
            debitItem = other.before
            detached = true
        }
    }

    private class AlternateSlot(
        val slot: Int,
        item: ItemStack?,
    ) {
        val live = item ?: ItemStack.empty()
        val before = live.clone()
    }

    // A replacement may precede context creation (support interaction) or follow it
    // (buildability or vibration). Only the former is debited before placement dispatch.
    fun hasEarlyDebit(): Boolean = PaperStackIdentity.same(candidate, context) || candidate.amount < debitItem.amount
}

/** Track the stack before placement listeners run, through dispatch and Paper's subsequent item use. */
internal class BedItemUses(
    private val refunds: BedRefunds,
) {
    // Resolve the Paper bridge during listener setup, before accepting any placement.
    private val identity = PaperStackIdentity
    private val captures = mutableMapOf<BlockMultiPlaceEvent, Capture>()
    private val interactions = mutableMapOf<UUID, BedInteraction>()
    private val itemUses = mutableMapOf<UUID, BedPlacementRefund>()
    private val cancelled = mutableSetOf<BedPlacementRefund>()

    private class Capture(
        val mode: GameMode,
        val debitMode: GameMode,
        val hasRemainder: Boolean,
        val refund: BedPlacementRefund?,
    )

    fun refund(event: BlockMultiPlaceEvent): BedPlacementRefund? = captures[event]?.refund

    fun requiresVeto(event: BlockMultiPlaceEvent): Boolean {
        val capture = captures[event] ?: return false
        return capture.hasRemainder || capture.mode != capture.debitMode || capture.mode != event.player.gameMode
    }

    fun beforePlacement(event: PlayerInteractEvent) {
        val player = event.player
        interactions.remove(player.uniqueId)
        val item = event.item
        val hand = event.hand
        if (item?.type == Material.WHITE_BED && hand != null && event.useItemInHand() != Event.Result.DENY) {
            val context = player.inventory.getItem(hand)
            val slot = player.inventory.heldItemSlot.takeIf { hand == EquipmentSlot.HAND }
            interactions[player.uniqueId] =
                BedInteraction(player.gameMode, hand, slot, item, context, !identity.same(item, context))
        }
    }

    fun observeBuild(player: Player) {
        interactions[player.uniqueId]?.observeBuild(player)
    }

    fun beforeConsumption(player: Player) {
        // Paper 273 dispatches BLOCK_PLACE and then each vibration receiver before consuming the item.
        interactions[player.uniqueId]?.beforeConsumption(player)
    }

    fun captureItem(event: BlockMultiPlaceEvent) {
        val interaction = interactions.remove(event.player.uniqueId)?.takeIf { it.hand == event.hand }
        if (event.blockPlaced.type == Material.WHITE_BED) {
            // Paper computes consumption before dispatching BlockMultiPlaceEvent.
            val mode = interaction?.mode ?: event.player.gameMode
            val debitMode = interaction?.debitMode ?: mode
            val refund = if (debitMode == GameMode.CREATIVE) null else BedPlacementRefund.capture(event, interaction)
            // Paper grants the receiver's remainder after USE_ITEM. It cannot be reclaimed safely on rollback.
            val receiver = interaction?.receiver ?: event.itemInHand
            val hasRemainder =
                debitMode != GameMode.CREATIVE && receiver.hasItemMeta() && receiver.itemMeta.hasUseRemainder()
            captures[event] = Capture(mode, debitMode, hasRemainder, refund)
        }
    }

    fun finishDispatch(event: BlockMultiPlaceEvent) {
        val refund = captures.remove(event)?.refund ?: return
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
    private val beforeUse: ItemStack,
    private val debitItem: ItemStack,
    private val earlyDebit: Boolean,
) {
    private val id = UUID.randomUUID()
    private var consumed = earlyDebit

    fun expectsDebit(event: BlockMultiPlaceEvent): Boolean {
        // Switching the selected hotbar slot does not detach the receiver from its original slot.
        val inventory = event.player.inventory
        val stack = if (mainHandSlot == null) inventory.itemInOffHand else inventory.getItem(mainHandSlot)
        return earlyDebit || (liveStack == beforeUse && stack != null && PaperStackIdentity.same(liveStack, stack))
    }

    fun observeItemUse() {
        // Physics can change the count again between the debit and USE_ITEM.
        consumed = true
    }

    fun enqueueIfConsumed(refunds: BedRefunds): Boolean {
        val item = debitItem.asOne()
        return !consumed || refunds.enqueue(id, playerId, mainHandSlot, item)
    }

    companion object {
        fun capture(
            event: BlockMultiPlaceEvent,
            interaction: BedInteraction?,
        ): BedPlacementRefund? {
            val stack = event.itemInHand
            interaction?.resolveSlot()
            val initial = interaction?.debitItem ?: stack.clone()
            val player = event.player
            // A listener can replace the hand with another material. Paper still places the white
            // bed from the receiver but consumes the item from the detached context.
            val refundable =
                if (interaction?.detached == true) interaction.hasEarlyDebit() else initial.type == Material.WHITE_BED
            if (initial.isEmpty || !refundable) {
                return null
            }

            val slot =
                interaction?.mainHandSlot ?: player.inventory.heldItemSlot.takeIf { event.hand == EquipmentSlot.HAND }
            return BedPlacementRefund(
                player.uniqueId,
                slot,
                interaction?.receiver ?: stack,
                interaction?.beforeUse ?: initial,
                initial,
                interaction?.detached == true,
            )
        }
    }
}
