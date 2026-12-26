// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.event.block.BlockPlaceEvent
import ru.h1karo.sharecontrol.core.blocks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.InspectBlockMark
import ru.h1karo.sharecontrol.core.blocks.OrdinaryReplacementDecision
import ru.h1karo.sharecontrol.core.blocks.OrdinaryReplacementResult
import ru.h1karo.sharecontrol.core.blocks.StoredMarkSetResult
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.paper.worldpolicy.RulesMessages
import java.util.logging.Level
import java.util.logging.Logger

internal class SingleBlockPlacement(
    private val logger: Logger,
    private val marks: BlockMarks,
    private val pending: PendingBlockChanges,
    private val markCleanup: BlockMarkCleanup,
) {
    private val inspectBlockMark = InspectBlockMark(marks)

    fun placeCreative(
        event: BlockPlaceEvent,
        onDenied: (Message) -> Unit,
    ): Boolean {
        val block = event.blockPlaced
        if (block.type == Material.WHITE_BED || pending.contains(block)) {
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
                previousMark.mark.materialKey != Material.WHITE_BED.key.key &&
                    queueCreativePlacement(event, target, previousMark.mark)
            }

            BlockMarkReadResult.Unavailable -> {
                onDenied(RulesMessages.markUnavailable())
                false
            }
        }
    }

    fun placeOrdinary(
        event: BlockPlaceEvent,
        onDenied: (Message) -> Unit,
    ): Boolean {
        val block = event.blockReplacedState.block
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
                decision.expectedMark.materialKey != Material.WHITE_BED.key.key &&
                    markCleanup.queue(block, decision.expectedMark) { target.accepted(event) }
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
        if (!target.accepted(event)) {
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

    private data class PlacementTarget(
        val block: Block,
        val material: Material,
    ) {
        fun accepted(event: BlockPlaceEvent): Boolean = !event.isCancelled && event.canBuild() && block.type == material
    }
}
