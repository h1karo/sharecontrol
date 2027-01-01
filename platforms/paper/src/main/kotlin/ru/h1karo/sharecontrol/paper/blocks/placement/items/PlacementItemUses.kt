// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.placement.items

import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.player.PlayerInteractEvent
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.SaveBedRefund
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses
import java.util.UUID
import java.util.logging.Logger

/** Protect the source profile through native placement and attribute confirmed bed debits. */
internal class PlacementItemUses(
    private val refunds: SaveBedRefund,
    private val actions: ProfileActionGuard,
    private val inventoryUses: ProfileInventoryUses,
    private val checks: PlacementItemChecks,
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

    fun findRefund(event: BlockMultiPlaceEvent): BedPlacementRefund? = captures[event]?.refund

    fun committed(refund: BedPlacementRefund) = refund.committed(refunds)

    /** False leaves the same rollback pending until the queue can accept its evidence. */
    fun settleRollback(refund: BedPlacementRefund): Boolean =
        try {
            refund.enqueueIfConsumed(refunds)
            true
        } catch (_: SaveBedRefund.PublicationFailure) {
            false
        } catch (_: SaveBedRefund.Conflict) {
            false
        }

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
        if (!checks.isBlockItem(receiver) && !checks.isBlockItem(player.inventory.getItem(hand))) {
            return
        }

        val owner = actions.findReadyMode(player)
        if (owner != null) {
            inventoryUses.reservePlacementUntilTickEnd(player)
        }

        if (receiver?.type == Material.WHITE_BED) {
            interactions[player.uniqueId] =
                BedInteraction.capture(player.gameMode, hand, player, receiver, event.clickedBlock, owner, checks)
        }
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
                BedInteraction.capture(
                    intent.mode,
                    intent.hand,
                    player,
                    intent.receiver,
                    null,
                    actions.findReadyMode(player),
                    checks,
                )
        }
    }

    fun beforeConsumption(player: Player) {
        // Paper 273 dispatches BLOCK_PLACE and then each vibration receiver before consuming the item.
        interactions[player.uniqueId]?.beforeConsumption(player, actions.findReadyMode(player))
    }

    fun captureItem(event: BlockMultiPlaceEvent) {
        val interaction = interactions.remove(event.player.uniqueId)?.takeIf { it.hand == event.hand }
        if (event.blockPlaced.type == Material.WHITE_BED) {
            // Paper computes consumption before dispatching BlockMultiPlaceEvent.
            val mode = interaction?.mode ?: event.player.gameMode
            val debitMode = interaction?.debitMode ?: mode
            val refund =
                if (debitMode == GameMode.CREATIVE) {
                    null
                } else {
                    BedPlacementRefund.capture(event, interaction, checks)
                }

            // Paper grants the receiver's remainder after USE_ITEM. It cannot be reclaimed safely on rollback.
            val receiver = interaction?.beforeUse ?: event.itemInHand
            val hasRemainder =
                debitMode != GameMode.CREATIVE && receiver.hasItemMeta() && receiver.itemMeta.hasUseRemainder()
            refund?.recordEarlyDebit(event.player, refunds)
            captures[event] = Capture(mode = mode, debitMode = debitMode, hasRemainder, refund)
        }
    }

    fun finishDispatch(
        event: BlockPlaceEvent,
        logger: Logger,
    ) {
        if (!event.isCancelled && event.canBuild()) {
            inventoryUses.reserveUntilTickEnd(event.player)
        }

        val placement = event as? BlockMultiPlaceEvent ?: return
        val capture = captures.remove(placement) ?: return
        val refund = capture.refund
        if (event.isCancelled || !event.canBuild()) {
            // A veto rolls back the receiver, but cannot undo consumption from a detached context stack.
            if (refund != null && refund.consumed) {
                cancelled[refund] = refund.cancelledRollback(placement, logger)
            }
        } else {
            val player = event.player
            if (refund != null && refund.expectsDebit(placement)) {
                refund.bindStagedProfile(actions.findReadyMode(player))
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

        for ((refund, confirmRollback) in cancelled.toMap()) {
            val restored = confirmRollback()
            if (!restored) {
                cancelled.keys.remove(refund)
                continue
            }

            // Once confirmed, only publication remains. A later placement can reuse the position.
            cancelled[refund] = { true }
            val settled = settleRollback(refund)
            if (settled) {
                cancelled.keys.remove(refund)
            }
        }
    }
}
