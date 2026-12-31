// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.core.profiles.inventory.ItemData
import ru.h1karo.sharecontrol.paper.blocks.position.position
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses
import java.util.UUID
import java.util.logging.Logger

internal fun interface SaveBedRefund {
    fun enqueue(refund: PendingBedRefund): Boolean

    fun record(
        player: Player,
        refund: PendingBedRefund,
    ): Boolean = true

    fun committed(refund: PendingBedRefund) = Unit
}

/** Paper creates distinct Bukkit mirrors even for the same stack. Compare the backing objects by identity. */
private object PaperStackIdentity {
    private val unwrap =
        Class
            .forName("org.bukkit.craftbukkit.inventory.CraftItemStack")
            .getMethod("unwrap", ItemStack::class.java)
    private val item = unwrap.returnType.getMethod("getItem")
    private val blockItem = Class.forName("net.minecraft.world.item.BlockItem")

    fun same(
        first: ItemStack,
        second: ItemStack,
    ): Boolean = unwrap.invoke(null, first) === unwrap.invoke(null, second)

    fun isBlockItem(stack: ItemStack?): Boolean =
        stack != null && !stack.isEmpty && blockItem.isInstance(item.invoke(unwrap.invoke(null, stack)))
}

/** Paper calls useOn on the receiver, but UseOnContext takes the slot after interaction. */
@Suppress("LongParameterList")
internal class BedInteraction(
    val mode: GameMode,
    val hand: EquipmentSlot,
    player: Player,
    val receiver: ItemStack,
    val support: Block?,
    profile: ProfileMode?,
    sameStack: (ItemStack, ItemStack) -> Boolean,
) {
    val mainHandSlot = player.inventory.heldItemSlot.takeIf { hand == EquipmentSlot.HAND }
    private val context = player.inventory.getItem(hand)
    val detached = !sameStack(receiver, context)
    val beforeUse = receiver.clone()
    var debitMode = mode
        private set
    var debitItem = context.clone()
        private set
    var debitProfile = profile
        private set

    fun beforeConsumption(
        player: Player,
        profile: ProfileMode?,
    ) {
        debitMode = player.gameMode
        debitProfile = profile
        val inventory = player.inventory
        val slot = if (mainHandSlot == null) inventory.itemInOffHand else inventory.getItem(mainHandSlot)
        // A second replacement can detach the context itself before Paper consumes from it.
        debitItem =
            if (detached && (slot == null || !PaperStackIdentity.same(context, slot))) {
                ItemStack.empty()
            } else {
                context.clone()
            }
    }
}

/** Protect the source profile through native placement and attribute confirmed bed debits. */
internal class PlacementItemUses(
    val refunds: SaveBedRefund,
    private val actions: ProfileActionGuard,
    private val inventoryUses: ProfileInventoryUses,
    // Resolve the Paper bridge during listener setup, before accepting any placement.
    private val sameStack: (ItemStack, ItemStack) -> Boolean = PaperStackIdentity::same,
    private val isBlockItem: (ItemStack?) -> Boolean = PaperStackIdentity::isBlockItem,
) {
    private val captures = mutableMapOf<BlockMultiPlaceEvent, Capture>()
    private val interactions = mutableMapOf<UUID, BedInteraction>()
    private val itemUses = mutableMapOf<UUID, BedPlacementRefund>()
    private val cancelled = mutableMapOf<BedPlacementRefund, () -> Boolean>()

    private class Capture(
        val mode: GameMode,
        val debitMode: GameMode,
        val hasRemainder: Boolean,
        val refund: BedPlacementRefund?,
    )

    fun refund(event: BlockMultiPlaceEvent): BedPlacementRefund? = captures[event]?.refund

    fun enqueue(refund: BedPlacementRefund): Boolean = refund.enqueueIfConsumed(refunds)

    fun requiresVeto(event: BlockMultiPlaceEvent): Boolean {
        val capture = captures[event] ?: return false
        val changed = capture.mode != capture.debitMode || capture.mode != event.player.gameMode
        return capture.hasRemainder || changed || inventoryUses.placementConflicted(event.player)
    }

    fun beforePlacement(event: PlayerInteractEvent) {
        val player = event.player
        interactions.remove(player.uniqueId)
        val hand = event.hand
        if (hand == null || event.useItemInHand() == Event.Result.DENY) {
            return
        }

        val receiver = event.item
        // Paper can reread the hand after the interaction, even when the event had a block target.
        if (!isBlockItem(receiver) && !isBlockItem(player.inventory.getItem(hand))) {
            return
        }

        val owner = actions.readyMode(player)
        if (owner != null) {
            inventoryUses.beginPlacement(player)
        }

        if (receiver?.type == Material.WHITE_BED) {
            interactions[player.uniqueId] =
                BedInteraction(player.gameMode, hand, player, receiver, event.clickedBlock, owner, sameStack)
        }
    }

    fun reserve(player: Player) {
        inventoryUses.begin(player)
    }

    fun afterSupportInteraction(
        player: Player,
        block: Block,
    ) {
        val intent = interactions[player.uniqueId] ?: return
        if (intent.support == block) {
            // The clicked ore runs before UseOnContext. Buildability runs after it and
            // cannot distinguish a context debit from an unrelated inventory edit.
            interactions[player.uniqueId] =
                BedInteraction(
                    intent.mode,
                    intent.hand,
                    player,
                    intent.receiver,
                    null,
                    actions.readyMode(player),
                    sameStack,
                )
        }
    }

    fun beforeConsumption(player: Player) {
        // Paper 273 dispatches BLOCK_PLACE and then each vibration receiver before consuming the item.
        interactions[player.uniqueId]?.beforeConsumption(player, actions.readyMode(player))
    }

    fun captureItem(event: BlockMultiPlaceEvent) {
        val interaction = interactions.remove(event.player.uniqueId)?.takeIf { it.hand == event.hand }
        if (event.blockPlaced.type == Material.WHITE_BED) {
            // Paper computes consumption before dispatching BlockMultiPlaceEvent.
            val mode = interaction?.mode ?: event.player.gameMode
            val debitMode = interaction?.debitMode ?: mode
            val refund = if (debitMode == GameMode.CREATIVE) null else BedPlacementRefund.capture(event, interaction)
            // Paper grants the receiver's remainder after USE_ITEM. It cannot be reclaimed safely on rollback.
            val receiver = interaction?.beforeUse ?: event.itemInHand
            val hasRemainder =
                debitMode != GameMode.CREATIVE && receiver.hasItemMeta() && receiver.itemMeta.hasUseRemainder()
            refund?.recordEarlyDebit(event.player, refunds)
            captures[event] = Capture(mode, debitMode, hasRemainder, refund)
        }
    }

    fun finishBedDispatch(
        event: BlockMultiPlaceEvent,
        logger: Logger,
    ) {
        val capture = captures.remove(event) ?: return
        val refund = capture.refund
        if (event.isCancelled || !event.canBuild()) {
            // A veto rolls back the receiver, but cannot undo consumption from a detached context stack.
            if (refund != null && refund.consumed) {
                cancelled[refund] = refund.cancelledRollback(event, logger)
            }
        } else {
            val player = event.player
            if (refund != null && refund.expectsDebit(event)) {
                refund.bindStagedProfile(actions.readyMode(player))
                itemUses[player.uniqueId] = refund
            }
        }
    }

    fun confirmBedDebit(player: Player) {
        itemUses.remove(player.uniqueId)?.observeItemUse(player, refunds)
    }

    fun finishTick() {
        interactions.clear()
        itemUses.clear()
        cancelled.entries.removeAll { (refund, confirmed) -> !confirmed() || enqueue(refund) }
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
    val id: UUID = UUID.randomUUID()
    private var debit: PendingBedRefund? = null
    private var queued = false
    private var owner: ProfileMode? = null

    val consumed: Boolean get() = debit != null

    fun cancelledRollback(
        event: BlockMultiPlaceEvent,
        logger: Logger,
    ): () -> Boolean {
        // Paper reverts a cancelled placement only after all event listeners return.
        val states = event.replacedBlockStates.toList()
        val reference = "Bed rollback $id for $playerId at ${states.map { it.block.position() }}"
        return {
            val vetoed = event.isCancelled || !event.canBuild()
            val restored =
                runCatching { vetoed && states.isNotEmpty() && states.all { it.block.blockData == it.blockData } }
                    .getOrDefault(false)
            if (restored) {
                logger.warning("$reference (cancelled placement).")
            } else {
                logger.warning("$reference could not be confirmed. Check the saved debit before recovery.")
            }

            restored
        }
    }

    fun expectsDebit(event: BlockMultiPlaceEvent): Boolean {
        // Switching the selected hotbar slot does not detach the receiver from its original slot.
        val inventory = event.player.inventory
        val stack = if (mainHandSlot == null) inventory.itemInOffHand else inventory.getItem(mainHandSlot)
        if (earlyDebit) {
            return true
        }

        return liveStack == beforeUse && stack != null && PaperStackIdentity.same(liveStack, stack)
    }

    fun recordEarlyDebit(
        player: Player,
        refunds: SaveBedRefund,
    ) {
        if (earlyDebit) {
            observeItemUse(player, refunds)
        }
    }

    fun observeItemUse(
        player: Player,
        refunds: SaveBedRefund,
    ) {
        if (debit != null) {
            return
        }

        // Physics can change the count again between the debit and USE_ITEM.
        val item = ItemData(debitItem.asOne().serializeAsBytes())
        val refund = PendingBedRefund(id, playerId, mainHandSlot, owner, item)
        if (refunds.record(player, refund)) {
            debit = refund
        }
    }

    fun committed(refunds: SaveBedRefund) {
        debit?.let(refunds::committed)
    }

    fun bindStagedProfile(profile: ProfileMode?) {
        if (!earlyDebit) {
            owner = profile
        }
    }

    fun enqueueIfConsumed(refunds: SaveBedRefund): Boolean {
        val refund = debit ?: return true
        return queued || refunds.enqueue(refund).also { queued = it }
    }

    companion object {
        fun capture(
            event: BlockMultiPlaceEvent,
            interaction: BedInteraction?,
        ): BedPlacementRefund? {
            val stack = event.itemInHand
            val initial = interaction?.debitItem ?: stack.clone()
            val player = event.player
            // A listener can replace the hand with another material. Paper still places the white
            // bed from the receiver but consumes the item from the detached context.
            if (initial.isEmpty || (interaction?.detached != true && initial.type != Material.WHITE_BED)) {
                return null
            }

            val slot =
                interaction?.mainHandSlot ?: player.inventory.heldItemSlot.takeIf { event.hand == EquipmentSlot.HAND }
            val refund =
                BedPlacementRefund(
                    player.uniqueId,
                    slot,
                    interaction?.receiver ?: stack,
                    interaction?.beforeUse ?: initial,
                    initial,
                    interaction?.detached == true,
                )
            if (interaction?.detached == true) {
                refund.owner = interaction.debitProfile
            }

            return refund
        }
    }
}
