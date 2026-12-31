// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.event.block.BlockPlaceEvent
import ru.h1karo.sharecontrol.core.blocks.actions.OrdinaryReplacementDecision
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkConflictException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkUnavailableException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.edit.InspectBlockMark
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.paper.blocks.changes.PendingBlockChanges
import ru.h1karo.sharecontrol.paper.blocks.diagnostics.MarkStorageDiagnostics
import ru.h1karo.sharecontrol.paper.blocks.position.position
import ru.h1karo.sharecontrol.paper.worldpolicy.RulesMessages
import java.util.logging.Level
import java.util.logging.Logger

internal class SingleBlockPlacement(
    private val logger: Logger,
    private val marks: BlockMarks,
    private val pending: PendingBlockChanges,
    private val markCleanup: BlockMarkCleanup,
) {
    private val failures = MarkStorageDiagnostics()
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
                queueCreativePlacement(event, target, BlockMarks.Expected.Absent)
                true
            }

            is BlockMarkReadResult.Marked -> {
                queueCreativePlacement(event, target, BlockMarks.Expected.Present(previousMark.mark))
                true
            }

            is BlockMarkReadResult.MaterialMismatch -> {
                if (previousMark.mark.materialKey == Material.WHITE_BED.key.key) {
                    false
                } else {
                    queueCreativePlacement(event, target, BlockMarks.Expected.Present(previousMark.mark))
                    true
                }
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
            OrdinaryReplacementDecision.Result.Allow -> {
                true
            }

            OrdinaryReplacementDecision.Result.DenyUnavailable -> {
                onDenied(RulesMessages.markUnavailable())
                false
            }

            is OrdinaryReplacementDecision.Result.ClearPreviousMark -> {
                if (decision.expectedMark.materialKey == Material.WHITE_BED.key.key) {
                    false
                } else {
                    markCleanup.queue(block, decision.expectedMark) { target.accepted(event) }
                    true
                }
            }
        }
    }

    private fun queueCreativePlacement(
        event: BlockPlaceEvent,
        target: PlacementTarget,
        expectedMark: BlockMarks.Expected,
    ) {
        val previous = event.blockReplacedState
        val attribution = BlockAttribution(event.player.uniqueId)
        pending.reserve(listOf(target.block)) {
            finishCreativePlacement(event, target, previous, attribution, expectedMark)
        }
    }

    private fun finishCreativePlacement(
        event: BlockPlaceEvent,
        target: PlacementTarget,
        previous: BlockState,
        attribution: BlockAttribution,
        expectedMark: BlockMarks.Expected,
    ): Boolean {
        if (!target.accepted(event)) {
            return true
        }

        val position = target.block.position()
        return try {
            marks.recordPlacement(position, target.material.key.key, attribution, expectedMark)
            true
        } catch (_: BlockMarkConflictException) {
            restoreReplacedBlock(target, previous, null)
        } catch (failure: BlockMarkUnavailableException) {
            restoreReplacedBlock(target, previous, failure)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun restoreReplacedBlock(
        target: PlacementTarget,
        previous: BlockState,
        failure: BlockMarkUnavailableException?,
    ): Boolean {
        val position = target.block.position()
        val restored =
            try {
                // The placement already finished. Revert without physics or block rewards.
                previous.update(true, false) && target.block.blockData == previous.blockData
            } catch (restoreFailure: RuntimeException) {
                if (failure != null && failure !== restoreFailure) {
                    failure.addSuppressed(restoreFailure)
                }

                target.reportRestoreFailure(logger, failure ?: restoreFailure)
                return false
            }

        if (!restored) {
            target.reportRestoreFailure(logger, failure)
        } else if (failure != null) {
            failures.report(logger, "record Creative placement at $position, restored previous block", failure)
        }

        return restored
    }

    private class PlacementTarget(
        val block: Block,
        val material: Material,
    ) {
        private val restoreFailures = MarkStorageDiagnostics()

        fun reportRestoreFailure(
            logger: Logger,
            failure: Throwable?,
        ) {
            restoreFailures.report(logger, "restore the block at ${block.position()}", failure, Level.SEVERE)
        }

        fun accepted(event: BlockPlaceEvent): Boolean = !event.isCancelled && event.canBuild() && block.type == material
    }
}
