// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.placement

import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.event.block.BlockMultiPlaceEvent
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchChange
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchRejection
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteException
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteResult
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.batch.CommitBlockMarkBatch
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.paper.blocks.beds.BedStructure
import ru.h1karo.sharecontrol.paper.blocks.changes.events.BlockActionDeniedException
import ru.h1karo.sharecontrol.paper.blocks.changes.events.BlockEventMessages
import ru.h1karo.sharecontrol.paper.blocks.changes.recovery.BlockStateRestore
import ru.h1karo.sharecontrol.paper.blocks.changes.recovery.RestoreBlockStates
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockChanges
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.ReservationException
import ru.h1karo.sharecontrol.paper.blocks.diagnostics.MarkStorageDiagnostics
import ru.h1karo.sharecontrol.paper.blocks.placement.items.BedPlacementRefund
import ru.h1karo.sharecontrol.paper.blocks.placement.items.PlacementItemUses
import ru.h1karo.sharecontrol.paper.blocks.position.position
import ru.h1karo.sharecontrol.paper.worldpolicy.RulesMessages
import java.util.UUID
import java.util.logging.Logger

/** Uses the full set of replacement states captured by Paper's placement transaction. */
internal class MultipartBlockPlacement(
    private val batches: BlockMarkBatches,
    private val pending: PendingBlockChanges,
    private val restore: RestoreBlockStates,
    private val itemUses: PlacementItemUses,
    private val messages: BlockEventMessages,
    private val logger: Logger,
) {
    private val failures = MarkStorageDiagnostics()
    private val commit = CommitBlockMarkBatch(batches)

    /** A cancellation before HIGHEST skips preparation. Capture veto evidence with the detached debit. */
    fun captureItem(event: BlockMultiPlaceEvent) {
        itemUses.captureItem(event)
        val refund = itemUses.findRefund(event)
        if (refund?.consumed != true) {
            return
        }

        val blocks = event.replacedBlockStates.map { it.block }
        val positions = blocks.map(Block::position)
        val complete = blocks.size == 2 && isCompleteBed(event, blocks) && blocks.none(pending::contains)
        val before = if (complete) batches.readBatch(positions) else null
        refund.watchBedMarks {
            if (before is BlockMarkBatchReadResult.Available) {
                val current = batches.readBatch(positions)
                current is BlockMarkBatchReadResult.Available && current.snapshot.marks == before.snapshot.marks
            } else {
                false
            }
        }
    }

    /**
     * Authorize the replacement and reserve a complete bed for settlement.
     * @throws BlockActionDeniedException on a refused placement, with a notice for unreadable marks.
     * @throws ReservationException if the accepted pair cannot be held.
     */
    fun prepare(
        event: BlockMultiPlaceEvent,
        rules: BlockRules,
        creative: Boolean,
    ) {
        val previous = event.replacedBlockStates.toList()
        val blocks = previous.map { it.block }
        val snapshot = getSnapshot(blocks)
        if (itemUses.requiresVeto(event)) {
            throw BlockActionDeniedException()
        }

        val ordinary = !creative && snapshot.marks.values.all { it == null }
        validateReplacement(ordinary, snapshot)
        if (isCompleteBed(event, blocks)) {
            val mark =
                if (creative) {
                    BlockMark(Material.WHITE_BED.key.key, BlockAttribution(event.player.uniqueId), UUID.randomUUID())
                } else {
                    null
                }
            queue(event, rules, snapshot, previous, mark)
        } else if (!ordinary) {
            throw BlockActionDeniedException()
        }
    }

    private fun validateReplacement(
        ordinary: Boolean,
        snapshot: BlockMarkBatchSnapshot,
    ) {
        if (!ordinary && !mayReplace(snapshot)) {
            throw BlockActionDeniedException()
        }
    }

    private fun getSnapshot(blocks: List<Block>): BlockMarkBatchSnapshot {
        if (blocks.any(pending::contains)) {
            throw BlockActionDeniedException()
        }

        return when (val read = batches.readBatch(blocks.map(Block::position))) {
            is BlockMarkBatchReadResult.Available -> {
                read.snapshot
            }

            is BlockMarkBatchReadResult.Rejected -> {
                val unavailable = read.reason == BlockMarkBatchRejection.UNAVAILABLE
                throw BlockActionDeniedException(if (unavailable) RulesMessages.markUnavailable() else null)
            }
        }
    }

    // A previous bed's counterpart cannot be inferred from the new placement. Require intact removal first.
    private fun mayReplace(snapshot: BlockMarkBatchSnapshot): Boolean =
        snapshot.canWrite && snapshot.marks.values.none { it?.materialKey == Material.WHITE_BED.key.key }

    private fun isCompleteBed(
        event: BlockMultiPlaceEvent,
        blocks: List<Block>,
    ): Boolean {
        val structure = BedStructure.find(event.blockPlaced) ?: return false
        return structure.parts.toSet() == blocks.toSet() && structure.isComplete()
    }

    private fun queue(
        event: BlockMultiPlaceEvent,
        rules: BlockRules,
        snapshot: BlockMarkBatchSnapshot,
        previous: List<BlockState>,
        mark: BlockMark?,
    ) {
        val placed = previous.map { BlockStateRestore(it, it.block.blockData) }
        val refund = if (mark == null) itemUses.findRefund(event) else null
        val attempt = Attempt(event, rules, snapshot, placed, mark, refund)
        pending.reserve(previous.map(BlockState::getBlock), attempt::settle)
    }

    private inner class Attempt(
        private val event: BlockMultiPlaceEvent,
        private val rules: BlockRules,
        private val snapshot: BlockMarkBatchSnapshot,
        private val placed: List<BlockStateRestore>,
        private val mark: BlockMark?,
        private val refund: BedPlacementRefund?,
    ) {
        private val remaining = placed.toMutableList()
        private var rollbackReason: BlockMarkBatchRejection? = null
        private var restored = false
        private var unconfirmed = false
        private var recovery: BlockMarkBatchWriteException.Recovery? = null
        private var unresolvedTicks = 0

        fun settle(): Boolean =
            when {
                restored -> refund?.let(itemUses::settleRollback) ?: true
                event.isCancelled || !event.canBuild() -> true
                else -> settlePlacement()
            }

        private fun settlePlacement(): Boolean {
            val reason = rollbackReason ?: commitOrBeginRollback()
            return if (reason == null) {
                refund?.let(itemUses::committed)
                true
            } else {
                rollback(reason)
            }
        }

        private fun commitOrBeginRollback(): BlockMarkBatchRejection? =
            try {
                commitOrReject(placed, snapshot, rules, mark)
            } catch (failure: BlockMarkBatchWriteException) {
                failures.report(logger, "write bed marks at ${snapshot.marks.keys}", failure)
                if (failure.guarantee == BlockMarkBatchWriteException.Guarantee.UNCONFIRMED) {
                    unconfirmed = true
                    recovery = failure.recovery
                }

                BlockMarkBatchRejection.UNAVAILABLE
            }

        private fun rollback(reason: BlockMarkBatchRejection): Boolean {
            if (rollbackReason == null) {
                beginRollback(reason)
            }

            if (unconfirmed) {
                val recovered = recoverMarks()
                if (!recovered) {
                    return finishUnresolved()
                }

                unconfirmed = false
                recovery = null
            }

            return restoreBlocks(reason)
        }

        private fun restoreBlocks(reason: BlockMarkBatchRejection): Boolean {
            val identified = selectRollbackTargets(placed, remaining, snapshot, mark)
            if (!identified) {
                return finishUnresolved()
            }

            restored = restore.settle(remaining, reason.name)
            return if (!restored) false else refund?.let(itemUses::settleRollback) ?: true
        }

        private fun recoverMarks(): Boolean {
            val owned = placed.mapNotNull { if (it.matches()) it.previous.block.position() else null }.toSet()
            try {
                recovery?.retry(owned)
            } catch (retry: BlockMarkBatchWriteException) {
                failures.report(logger, "restore bed marks at ${snapshot.marks.keys}", retry)
            }

            // A replacement may make complete compensation impossible. Never accept our own partial revision.
            val read = batches.readBatch(snapshot.marks.keys.toList())
            val current = (read as? BlockMarkBatchReadResult.Available)?.snapshot ?: return false
            return snapshot.marks.all { (position, original) ->
                val stored = current.marks.getValue(position)
                when {
                    stored == original -> true
                    position !in owned -> stored == null || stored != mark
                    stored == mark || stored == null -> false
                    else -> stored.materialKey == Material.WHITE_BED.key.key
                }
            }
        }

        private fun finishUnresolved(): Boolean {
            unresolvedTicks++
            val exhausted = unresolvedTicks >= RECOVERY_TICKS
            if (exhausted) {
                logger.severe("Cannot establish bed ownership at ${snapshot.marks.keys}. Check both records.")
            }

            return exhausted
        }

        private fun beginRollback(reason: BlockMarkBatchRejection) {
            rollbackReason = reason
            if (refund != null) {
                val reference = "Bed rollback ${refund.id} for ${event.player.uniqueId}"
                logger.warning("$reference at ${snapshot.marks.keys} ($reason).")
            }

            if (reason == BlockMarkBatchRejection.UNAVAILABLE && event.player.isConnected) {
                messages.sendNotice(event.player, RulesMessages.markUnavailable())
            }
        }
    }

    private fun selectRollbackTargets(
        placed: List<BlockStateRestore>,
        remaining: MutableList<BlockStateRestore>,
        snapshot: BlockMarkBatchSnapshot,
        attempted: BlockMark?,
    ): Boolean {
        val ownership = placed.associateWith { it.ownership(batches, snapshot, attempted) }
        val intact = placed.all(BlockStateRestore::matches)
        // A white bed has no block entity identity on Paper 26.3. Wait for a readable record
        // before erasing an indistinguishable pair or issuing a refund.
        if (intact && ownership.values.all { it == Ownership.UNKNOWN }) {
            return false
        }

        if (intact && Ownership.REPLACED in ownership.values) {
            remaining.clear()
        } else {
            remaining.removeAll { ownership[it] == Ownership.REPLACED }
        }

        return true
    }

    private fun commitOrReject(
        placed: List<BlockStateRestore>,
        snapshot: BlockMarkBatchSnapshot,
        rules: BlockRules,
        mark: BlockMark?,
    ): BlockMarkBatchRejection? {
        if (mark == null && snapshot.marks.values.all { it == null }) {
            // Ordinary beds can span chunks. Recheck both records without attempting a cross-chunk write.
            return when (val read = batches.readBatch(snapshot.marks.keys.toList())) {
                is BlockMarkBatchReadResult.Available -> {
                    BlockMarkBatchRejection.CONFLICTING_MARK.takeIf { read.snapshot.marks != snapshot.marks }
                }

                is BlockMarkBatchReadResult.Rejected -> {
                    read.reason
                }
            }
        }

        return commitPlacement(placed, snapshot, rules, mark)
    }

    private fun commitPlacement(
        placed: List<BlockStateRestore>,
        snapshot: BlockMarkBatchSnapshot,
        rules: BlockRules,
        mark: BlockMark?,
    ): BlockMarkBatchRejection? {
        if (!placed.all(BlockStateRestore::matches)) {
            return BlockMarkBatchRejection.MATERIAL_CHANGED
        }

        val changes =
            placed.associate { (previous, applied) ->
                previous.block.position() to BlockMarkBatchChange(applied.material.key.key, mark)
            }
        return when (val result = commit(snapshot, changes, rules)) {
            BlockMarkBatchWriteResult.Applied, BlockMarkBatchWriteResult.Unchanged -> null
            is BlockMarkBatchWriteResult.Rejected -> result.reason
        }
    }

    private enum class Ownership { ORIGINAL, REPLACED, UNKNOWN }

    // A different bed can have identical BlockData. Recheck ownership on rollback retries too.
    private fun BlockStateRestore.ownership(
        batches: BlockMarkBatches,
        snapshot: BlockMarkBatchSnapshot,
        attempted: BlockMark?,
    ): Ownership {
        val position = previous.block.position()
        val read = batches.readBatch(listOf(position))
        val current = (read as? BlockMarkBatchReadResult.Available)?.snapshot ?: return Ownership.UNKNOWN
        val mark = current.marks[position]
        return when {
            mark == null || mark == attempted || mark == snapshot.marks[position] -> Ownership.ORIGINAL
            mark.materialKey == applied.material.key.key -> Ownership.REPLACED
            else -> Ownership.ORIGINAL
        }
    }

    private companion object {
        const val RECOVERY_TICKS = 20
    }
}
