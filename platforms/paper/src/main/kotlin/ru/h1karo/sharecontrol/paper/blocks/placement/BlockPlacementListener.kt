// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.placement

import com.destroystokyo.paper.event.server.ServerTickEndEvent
import org.bukkit.GameEvent
import org.bukkit.Material
import org.bukkit.Statistic
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.block.BlockReceiveGameEvent
import org.bukkit.event.entity.EntityChangeBlockEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerStatisticIncrementEvent
import org.bukkit.event.world.GenericGameEvent
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.blocks.actions.CreativePlacementDecision
import ru.h1karo.sharecontrol.core.blocks.policy.BlockPermissions
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.blocks.changes.events.BlockActionDeniedException
import ru.h1karo.sharecontrol.paper.blocks.changes.events.BlockEventMessages
import ru.h1karo.sharecontrol.paper.blocks.changes.events.BlockEventVeto
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockChanges
import ru.h1karo.sharecontrol.paper.blocks.placement.items.PlacementItemUses
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.context.playerMode
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.worldpolicy.RulesMessages
import java.util.logging.Logger

@Suppress("LongParameterList")
internal class BlockPlacementListener(
    private val settings: PluginSettings,
    private val access: PaperAccess,
    private val pending: PendingBlockChanges,
    private val single: SingleBlockPlacement,
    private val multipart: MultipartBlockPlacement,
    private val eventMessages: BlockEventMessages,
    private val actions: ProfileActionGuard,
    private val itemUses: PlacementItemUses,
    private val logger: Logger,
) : Listener {
    private val veto = BlockEventVeto()

    @EventHandler(priority = EventPriority.MONITOR)
    fun beforePlacement(event: PlayerInteractEvent) {
        if (event.action == Action.RIGHT_CLICK_BLOCK || event.action == Action.RIGHT_CLICK_AIR) {
            itemUses.beforePlacement(event)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun afterSupportInteraction(event: EntityChangeBlockEvent) {
        val player = event.entity as? Player ?: return
        // A listener can replace the clicked ore while cancelling its activation.
        if (event.to == Material.REDSTONE_ORE || event.to == Material.DEEPSLATE_REDSTONE_ORE) {
            itemUses.afterSupportInteraction(player, event.block)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun beforeConsumption(event: GenericGameEvent) {
        if (!event.isAsynchronous && event.event == GameEvent.BLOCK_PLACE) {
            val player = event.entity as? Player ?: return
            itemUses.beforeConsumption(player)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onVibration(event: BlockReceiveGameEvent) {
        if (event.event == GameEvent.BLOCK_PLACE) {
            val player = event.entity as? Player ?: return
            itemUses.beforeConsumption(player)
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun capturePlacementItem(event: BlockPlaceEvent) {
        if (event is BlockMultiPlaceEvent) {
            itemUses.captureItem(event)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPlace(event: BlockPlaceEvent) {
        veto.apply(event, { eventMessages.sendNotice(event.player, it) }) {
            if (actions.blocks(event.player)) {
                throw BlockActionDeniedException()
            }

            preparePlacement(event)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun finishPlaceDispatch(event: BlockPlaceEvent) {
        actions.veto(event.player, event)
        veto.finish(event, { eventMessages.sendNotice(event.player, it) }) { preparePlacement(event) }

        itemUses.finishDispatch(event, logger)
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun observePlacementDebit(event: PlayerStatisticIncrementEvent) {
        // Paper awards USE_ITEM after applying the accepted placement's stack change.
        if (event.statistic == Statistic.USE_ITEM && event.material == Material.WHITE_BED) {
            itemUses.confirmBedDebit(event.player)
        }
    }

    /** Authorize and prepare one placement or throw [BlockActionDeniedException] with its optional notice. */
    private fun preparePlacement(event: BlockPlaceEvent) {
        val snapshot = settings.current.worlds
        val mode = event.player.gameMode.playerMode()
        val rules = snapshot.resolve(event.blockPlaced.world.name)
        val materialKey = event.blockPlaced.type.key.key
        val permission =
            if (mode == PlayerMode.CREATIVE) {
                access.checkAndReportFailure(event.player, BlockPermissions.PLACE)
            } else {
                ActionAccessResult.Allowed
            }

        val decision = CreativePlacementDecision.decide(mode, rules, permission, materialKey)
        val creative = getPlacementMode(decision, materialKey)
        pending.handleReservationFailure(onFailure = { throw BlockActionDeniedException() }) {
            if (event is BlockMultiPlaceEvent) {
                multipart.prepare(event, rules, creative)
            } else if (creative) {
                single.prepareCreative(event)
            } else {
                single.prepareOrdinary(event)
            }
        }
    }

    /** Return the approved Creative flag or throw [BlockActionDeniedException] with the original reason. */
    private fun getPlacementMode(
        decision: CreativePlacementDecision.Result,
        materialKey: String,
    ): Boolean =
        when (decision) {
            CreativePlacementDecision.Result.MarkCreativeBlock -> {
                true
            }

            CreativePlacementDecision.Result.AllowOrdinaryPlacement -> {
                false
            }

            CreativePlacementDecision.Result.AccessDenied -> {
                val notice = RulesMessages.creativePlacePermissionDenied(BlockPermissions.PLACE.node)
                throw BlockActionDeniedException(notice)
            }

            is CreativePlacementDecision.Result.MaterialDenied -> {
                throw BlockActionDeniedException(RulesMessages.creativeMaterialDenied(decision.denial, materialKey))
            }
        }

    @EventHandler
    @Suppress("UNUSED_PARAMETER")
    fun onTickEnd(event: ServerTickEndEvent) {
        itemUses.finishTick()
        pending.settle()
    }
}
