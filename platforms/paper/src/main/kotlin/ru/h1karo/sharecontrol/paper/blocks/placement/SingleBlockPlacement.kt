// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.placement

import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.event.block.BlockPlaceEvent
import ru.h1karo.sharecontrol.core.blocks.actions.OrdinaryReplacementDecision
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkConflictException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkUnavailableException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.edit.InspectBlockMark
import ru.h1karo.sharecontrol.paper.blocks.changes.events.BlockActionDeniedException
import ru.h1karo.sharecontrol.paper.blocks.changes.recovery.BlockMarkCleanup
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockChanges
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.ReservationException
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

    /** Reserve a conditional mark write or throw [BlockActionDeniedException] or [ReservationException]. */
    fun prepareCreative(event: BlockPlaceEvent) {
        val block = event.blockPlaced
        if (block.type == Material.WHITE_BED || pending.contains(block)) {
            throw BlockActionDeniedException()
        }

        val target = PlacementTarget(block, block.type)
        val position = block.position()
        val previous = inspectBlockMark(position, target.material.key.key)
        val expected =
            when (previous) {
                BlockMarkReadResult.Unmarked -> {
                    BlockMarks.Expected.Absent
                }

                is BlockMarkReadResult.Marked -> {
                    BlockMarks.Expected.Present(previous.mark)
                }

                is BlockMarkReadResult.MaterialMismatch -> {
                    rejectBedMark(previous.mark)

                    BlockMarks.Expected.Present(previous.mark)
                }

                BlockMarkReadResult.Unavailable -> {
                    throw BlockActionDeniedException(RulesMessages.markUnavailable())
                }
            }
        queueCreativePlacement(event, target, expected)
    }

    /** Reserve any required cleanup or throw [BlockActionDeniedException] or [ReservationException]. */
    fun prepareOrdinary(event: BlockPlaceEvent) {
        val block = event.blockReplacedState.block
        if (pending.contains(block)) {
            throw BlockActionDeniedException()
        }

        val target = PlacementTarget(block, block.type)
        val position = block.position()
        val previous = inspectBlockMark(position, target.material.key.key)
        when (val decision = OrdinaryReplacementDecision.decide(previous)) {
            OrdinaryReplacementDecision.Result.Allow -> {
                return
            }

            OrdinaryReplacementDecision.Result.DenyUnavailable -> {
                throw BlockActionDeniedException(RulesMessages.markUnavailable())
            }

            is OrdinaryReplacementDecision.Result.ClearPreviousMark -> {
                rejectBedMark(decision.expectedMark)

                markCleanup.queue(block, decision.expectedMark) { target.accepted(event) }
            }
        }
    }

    private fun rejectBedMark(mark: BlockMark) {
        if (mark.materialKey == Material.WHITE_BED.key.key) {
            throw BlockActionDeniedException()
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
                val updated = previous.update(true, false)
                updated && target.block.blockData == previous.blockData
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
