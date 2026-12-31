// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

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
import ru.h1karo.sharecontrol.core.blocks.BlockPermissions
import ru.h1karo.sharecontrol.core.blocks.BlockRules
import ru.h1karo.sharecontrol.core.blocks.CreativeMaterialEligibility
import ru.h1karo.sharecontrol.core.blocks.CreativePlacementDecision
import ru.h1karo.sharecontrol.core.blocks.CreativePlacementDenial
import ru.h1karo.sharecontrol.core.blocks.CreativePlacementResult
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.context.playerMode
import ru.h1karo.sharecontrol.paper.event.profiles.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.worldpolicy.RulesMessages

@Suppress("LongParameterList")
internal class BlockOriginListener(
    private val settings: PluginSettings,
    private val access: PaperAccess,
    private val pending: PendingBlockChanges,
    private val single: SingleBlockPlacement,
    private val multipart: MultipartBlockPlacement,
    private val eventMessages: BlockEventMessages,
    private val actions: ProfileActionGuard,
) : Listener {
    private val veto = BlockEventVeto()

    @EventHandler(priority = EventPriority.MONITOR)
    fun beforePlacement(event: PlayerInteractEvent) {
        if (event.action == Action.RIGHT_CLICK_BLOCK || event.action == Action.RIGHT_CLICK_AIR) {
            multipart.itemUses.beforePlacement(event)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun afterSupportInteraction(event: EntityChangeBlockEvent) {
        val player = event.entity as? Player ?: return
        // A listener can replace the clicked ore while cancelling its activation.
        if (event.to == Material.REDSTONE_ORE || event.to == Material.DEEPSLATE_REDSTONE_ORE) {
            multipart.itemUses.afterSupportInteraction(player, event.block)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun beforeConsumption(event: GenericGameEvent) {
        if (!event.isAsynchronous && event.event == GameEvent.BLOCK_PLACE) {
            val player = event.entity as? Player ?: return
            multipart.itemUses.beforeConsumption(player)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onVibration(event: BlockReceiveGameEvent) {
        if (event.event == GameEvent.BLOCK_PLACE) {
            val player = event.entity as? Player ?: return
            multipart.itemUses.beforeConsumption(player)
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun capturePlacementItem(event: BlockPlaceEvent) {
        if (event is BlockMultiPlaceEvent) {
            multipart.itemUses.captureItem(event)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPlace(event: BlockPlaceEvent) {
        var denial: Message? = null
        veto.apply(event, { !actions.blocks(event.player) && permitsPlacement(event) { denial = it } }) {
            denial?.let { eventMessages.sendNotice(event.player, it) }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun finishPlaceDispatch(event: BlockPlaceEvent) {
        actions.veto(event.player, event)
        var denial: Message? = null
        veto.finish(event, { permitsPlacement(event) { denial = it } }) {
            denial?.let { eventMessages.sendNotice(event.player, it) }
        }

        if (!event.isCancelled && event.canBuild()) {
            multipart.itemUses.reserve(event.player)
        }

        if (event is BlockMultiPlaceEvent) {
            multipart.itemUses.finishBedDispatch(event, eventMessages.logger)
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun observePlacementDebit(event: PlayerStatisticIncrementEvent) {
        // Paper awards USE_ITEM after applying the accepted placement's stack change.
        if (event.statistic == Statistic.USE_ITEM && event.material == Material.WHITE_BED) {
            multipart.itemUses.confirmBedDebit(event.player)
        }
    }

    private fun permitsPlacement(
        event: BlockPlaceEvent,
        onDenied: (Message) -> Unit,
    ): Boolean {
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

        return when (val decision = CreativePlacementDecision.decide(mode, rules, permission, materialKey)) {
            CreativePlacementResult.MarkCreativeBlock -> {
                place(event, rules, creative = true, onDenied)
            }

            CreativePlacementResult.AllowOrdinaryPlacement -> {
                place(event, rules, creative = false, onDenied)
            }

            is CreativePlacementResult.Denied -> {
                when (decision.reason) {
                    CreativePlacementDenial.ACCESS_DENIED -> {
                        onDenied(RulesMessages.creativePlacePermissionDenied(BlockPermissions.PLACE.node))
                    }

                    CreativePlacementDenial.INELIGIBLE_MATERIAL -> {
                        val eligibility = rules.evaluateCreativeMaterial(materialKey)
                        if (eligibility is CreativeMaterialEligibility.Denied) {
                            onDenied(RulesMessages.creativeMaterialDenied(eligibility, materialKey))
                        }
                    }
                }

                false
            }
        }
    }

    private fun place(
        event: BlockPlaceEvent,
        rules: BlockRules,
        creative: Boolean,
        onDenied: (Message) -> Unit,
    ): Boolean =
        if (event is BlockMultiPlaceEvent) {
            multipart.permits(event, rules, creative, onDenied)
        } else if (creative) {
            single.placeCreative(event, onDenied)
        } else {
            single.placeOrdinary(event, onDenied)
        }

    @EventHandler
    @Suppress("UNUSED_PARAMETER")
    fun onTickEnd(event: ServerTickEndEvent) {
        multipart.itemUses.finishTick()
        pending.settle()
    }
}
