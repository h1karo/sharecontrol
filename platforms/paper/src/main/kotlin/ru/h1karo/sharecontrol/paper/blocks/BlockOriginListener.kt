// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.destroystokyo.paper.event.server.ServerTickEndEvent
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.block.BlockPlaceEvent
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.blocks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.BlockPermissions
import ru.h1karo.sharecontrol.core.blocks.CreativeMaterialEligibility
import ru.h1karo.sharecontrol.core.blocks.CreativePlacementDecision
import ru.h1karo.sharecontrol.core.blocks.CreativePlacementDenial
import ru.h1karo.sharecontrol.core.blocks.CreativePlacementResult
import ru.h1karo.sharecontrol.core.blocks.InspectBlockMark
import ru.h1karo.sharecontrol.core.blocks.OrdinaryReplacementDecision
import ru.h1karo.sharecontrol.core.blocks.OrdinaryReplacementResult
import ru.h1karo.sharecontrol.core.blocks.StoredMarkSetResult
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.event.profiles.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.worldpolicy.RulesMessages
import java.util.logging.Level

@Suppress("LongParameterList")
internal class BlockOriginListener(
    private val settings: PluginSettings,
    private val access: PaperAccess,
    private val marks: BlockMarks,
    private val pending: PendingBlockChanges,
    private val markCleanup: BlockMarkCleanup,
    private val eventMessages: BlockEventMessages,
    private val actions: ProfileActionGuard,
) : Listener {
    private val inspectBlockMark = InspectBlockMark(marks)
    private val veto = BlockEventVeto()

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
    }

    private fun permitsPlacement(
        event: BlockPlaceEvent,
        onDenied: (Message) -> Unit,
    ): Boolean {
        val snapshot = settings.current
        val mode = PlayerMode.valueOf(event.player.gameMode.name)
        val rules = snapshot.resolve(event.blockPlaced.world.name)
        val materialKey = event.blockPlaced.type.key.key
        val permission =
            if (mode == PlayerMode.CREATIVE) {
                access.check(event.player, BlockPermissions.PLACE)
            } else {
                ActionAccessResult.Allowed
            }

        return when (val decision = CreativePlacementDecision.decide(mode, rules, permission, materialKey)) {
            CreativePlacementResult.MarkCreativeBlock -> {
                placeCreative(event, onDenied)
            }

            CreativePlacementResult.AllowOrdinaryPlacement -> {
                placeOrdinary(event, onDenied)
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

    private fun placeCreative(
        event: BlockPlaceEvent,
        onDenied: (Message) -> Unit,
    ): Boolean {
        val block = event.blockPlaced
        if (event is BlockMultiPlaceEvent || pending.contains(block)) {
            return false
        }

        val target = PlacementTarget(block, block.type)
        val position = block.position()
        val materialKey = target.material.key.key
        return when (val previousMark = inspectBlockMark(position, materialKey)) {
            BlockMarkReadResult.Unmarked -> {
                queueCreativePlacement(event, target, null)
            }

            is BlockMarkReadResult.Marked -> {
                queueCreativePlacement(event, target, previousMark.mark)
            }

            is BlockMarkReadResult.MaterialMismatch -> {
                queueCreativePlacement(event, target, previousMark.mark)
            }

            BlockMarkReadResult.Unavailable -> {
                onDenied(RulesMessages.markUnavailable())
                false
            }
        }
    }

    private fun queueCreativePlacement(
        event: BlockPlaceEvent,
        target: PlacementTarget,
        expectedMark: BlockMark?,
    ): Boolean {
        val previous = event.blockReplacedState
        val attribution = BlockAttribution(event.player.uniqueId)
        return pending.add(target.block) { finishCreativePlacement(event, target, previous, attribution, expectedMark) }
    }

    private fun finishCreativePlacement(
        event: BlockPlaceEvent,
        target: PlacementTarget,
        previous: BlockState,
        attribution: BlockAttribution,
        expectedMark: BlockMark?,
    ): Boolean {
        if (!accepted(event, target)) {
            return true
        }

        val position = target.block.position()
        val result = marks.recordPlacement(position, target.material.key.key, attribution, expectedMark)
        return result == StoredMarkSetResult.Marked || restoreReplacedBlock(target, previous, result)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun restoreReplacedBlock(
        target: PlacementTarget,
        previous: BlockState,
        failure: StoredMarkSetResult,
    ): Boolean {
        val position = target.block.position()
        val logger = eventMessages.logger
        return try {
            // The placement already finished. Revert without physics or block rewards.
            val restored = previous.update(true, false) && target.block.blockData == previous.blockData
            if (restored) {
                logger.warning("Reverted Creative placement at $position after a mark write failed ($failure).")
            } else {
                logger.severe("Cannot restore the block at $position after a mark write failed ($failure).")
            }

            restored
        } catch (restoreFailure: RuntimeException) {
            logger.log(Level.SEVERE, "Cannot restore the block at $position after a mark write failed.", restoreFailure)
            false
        }
    }

    private fun placeOrdinary(
        event: BlockPlaceEvent,
        onDenied: (Message) -> Unit,
    ): Boolean {
        val replaced =
            if (event is BlockMultiPlaceEvent) {
                event.replacedBlockStates
            } else {
                listOf(event.blockReplacedState)
            }

        return replaced.all { previous -> checkReplacement(event, previous.block, onDenied) }
    }

    private fun checkReplacement(
        event: BlockPlaceEvent,
        block: Block,
        onDenied: (Message) -> Unit,
    ): Boolean {
        if (pending.contains(block)) {
            return false
        }

        val target = PlacementTarget(block, block.type)
        val position = block.position()
        val previousMark = inspectBlockMark(position, target.material.key.key)
        return when (val decision = OrdinaryReplacementDecision.decide(previousMark)) {
            OrdinaryReplacementResult.Allow -> {
                true
            }

            OrdinaryReplacementResult.DenyUnavailable -> {
                onDenied(RulesMessages.markUnavailable())
                false
            }

            is OrdinaryReplacementResult.ClearPreviousMark -> {
                markCleanup.queue(block, decision.expectedMark) { accepted(event, target) }
            }
        }
    }

    @EventHandler
    @Suppress("UNUSED_PARAMETER")
    fun onTickEnd(event: ServerTickEndEvent) {
        pending.settle()
    }

    private fun accepted(
        event: BlockPlaceEvent,
        target: PlacementTarget,
    ): Boolean = !event.isCancelled && event.canBuild() && target.block.type == target.material

    private data class PlacementTarget(
        val block: Block,
        val material: Material,
    )
}
