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
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.event.block.BlockPlaceEvent
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.blocks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.BlockBreakDecision
import ru.h1karo.sharecontrol.core.blocks.BlockBreakResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.BlockPermissions
import ru.h1karo.sharecontrol.core.blocks.BlockRules
import ru.h1karo.sharecontrol.core.blocks.ClearBlockMark
import ru.h1karo.sharecontrol.core.blocks.ClearBlockMarkResult
import ru.h1karo.sharecontrol.core.blocks.CreativePlacementDecision
import ru.h1karo.sharecontrol.core.blocks.CreativePlacementResult
import ru.h1karo.sharecontrol.core.blocks.InspectBlockMark
import ru.h1karo.sharecontrol.core.blocks.OrdinaryReplacementDecision
import ru.h1karo.sharecontrol.core.blocks.OrdinaryReplacementResult
import ru.h1karo.sharecontrol.core.blocks.SetBlockMark
import ru.h1karo.sharecontrol.core.blocks.SetBlockMarkResult
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.worldpolicy.WorldPolicySettings
import java.util.logging.Level
import java.util.logging.Logger

internal class BlockOriginListener(
    private val logger: Logger,
    private val settings: WorldPolicySettings,
    private val access: PaperAccess,
    private val marks: BlockMarks,
    private val pending: PendingBlockChanges,
) : Listener {
    private val inspectBlockMark = InspectBlockMark(marks)
    private val clearBlockMark = ClearBlockMark(marks)

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPlace(event: BlockPlaceEvent) {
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

        when (CreativePlacementDecision.decide(mode, rules, permission, materialKey)) {
            CreativePlacementResult.MarkCreativeBlock -> placeCreative(event, rules)
            CreativePlacementResult.AllowOrdinaryPlacement -> placeOrdinary(event)
            is CreativePlacementResult.Denied -> event.isCancelled = true
        }
    }

    private fun placeCreative(
        event: BlockPlaceEvent,
        rules: BlockRules,
    ) {
        val block = event.blockPlaced
        if (event is BlockMultiPlaceEvent || pending.contains(block)) {
            event.isCancelled = true
            return
        }

        val target = PlacementTarget(block, block.type)
        val position = block.position()
        val materialKey = target.material.key.key
        if (inspectBlockMark(position, materialKey) == BlockMarkReadResult.Unavailable) {
            event.isCancelled = true
            return
        }

        val previous = event.blockReplacedState
        val attribution = BlockAttribution(event.player.uniqueId)
        if (!pending.add(block) { finishCreativePlacement(event, target, previous, attribution, rules) }) {
            event.isCancelled = true
        }
    }

    private fun finishCreativePlacement(
        event: BlockPlaceEvent,
        target: PlacementTarget,
        previous: BlockState,
        attribution: BlockAttribution,
        rules: BlockRules,
    ): Boolean {
        if (!accepted(event, target)) {
            return true
        }

        val position = target.block.position()
        val setBlockMark = SetBlockMark(marks, rules)
        val result = setBlockMark(position, target.material.key.key, attribution)
        return when (result) {
            SetBlockMarkResult.Marked, SetBlockMarkResult.AlreadyMarked -> true

            SetBlockMarkResult.IneligibleMaterial,
            SetBlockMarkResult.MaterialChanged,
            SetBlockMarkResult.Unavailable,
            -> restoreReplacedBlock(target, previous, result)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun restoreReplacedBlock(
        target: PlacementTarget,
        previous: BlockState,
        failure: SetBlockMarkResult,
    ): Boolean {
        val position = target.block.position()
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

    private fun placeOrdinary(event: BlockPlaceEvent) {
        val replaced =
            if (event is BlockMultiPlaceEvent) {
                event.replacedBlockStates
            } else {
                listOf(event.blockReplacedState)
            }

        for (previous in replaced) {
            val block = previous.block
            if (!checkReplacement(event, block)) {
                event.isCancelled = true
                return
            }
        }
    }

    private fun checkReplacement(
        event: BlockPlaceEvent,
        block: Block,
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
                false
            }

            is OrdinaryReplacementResult.ClearPreviousMark -> {
                queueMarkClear(block, decision.expectedMaterialKey) { accepted(event, target) }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onBreak(event: BlockBreakEvent) {
        val block = event.block
        if (pending.contains(block)) {
            event.isCancelled = true
            return
        }

        val snapshot = settings.current
        val rules = snapshot.resolve(block.world.name)
        val position = block.position()
        val mode = PlayerMode.valueOf(event.player.gameMode.name)
        val mark = inspectBlockMark(position, block.type.key.key)
        val bypass =
            snapshot.creativeAdmissionEnabled &&
                mark is BlockMarkReadResult.Marked &&
                access.check(event.player, BlockPermissions.BYPASS_PROTECTION) == ActionAccessResult.Allowed
        when (BlockBreakDecision.decide(mode, rules, mark, bypass)) {
            BlockBreakResult.Vanilla -> Unit
            BlockBreakResult.Protected -> event.isCancelled = true
            BlockBreakResult.DismantleWithoutRewards -> dismantle(event, mark as BlockMarkReadResult.Marked)
        }
    }

    private fun dismantle(
        event: BlockBreakEvent,
        mark: BlockMarkReadResult.Marked,
    ) {
        event.isDropItems = false
        event.expToDrop = 0

        val block = event.block
        val queued = queueMarkClear(block, mark.mark.materialKey) { !event.isCancelled && block.type.isAir }
        if (!queued) {
            event.isCancelled = true
        }
    }

    private fun queueMarkClear(
        block: Block,
        expectedMaterialKey: String,
        confirmed: () -> Boolean,
    ): Boolean {
        val position = block.position()
        var retries = 0
        return pending.add(block) {
            if (!confirmed() || clearBlockMark(position, expectedMaterialKey) != ClearBlockMarkResult.Unavailable) {
                true
            } else {
                if (retries == 0) {
                    logger.warning("Cannot clear the previous mark at $position. Retrying the conditional removal.")
                }

                retries++
                if (retries > CLEAR_RETRIES) {
                    logger.warning("Could not clear the previous mark at $position after $CLEAR_RETRIES retries.")
                }

                retries > CLEAR_RETRIES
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

    private companion object {
        const val CLEAR_RETRIES = 3
    }
}
