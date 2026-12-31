// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.event.block.BlockMultiPlaceEvent
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchChange
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchRejection
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchWriteResult
import ru.h1karo.sharecontrol.core.blocks.marks.batch.CommitBlockMarkBatch
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.paper.blocks.changes.PendingBlockChanges
import ru.h1karo.sharecontrol.paper.blocks.position.position
import ru.h1karo.sharecontrol.paper.worldpolicy.RulesMessages
import java.util.UUID

/** Uses the full set of replacement states captured by Paper's placement transaction. */
internal class MultipartBlockPlacement(
    private val batches: BlockMarkBatches,
    private val pending: PendingBlockChanges,
    private val restore: RestoreBlockStates,
    val itemUses: PlacementItemUses,
    private val messages: BlockEventMessages,
) {
    private val commit = CommitBlockMarkBatch(batches)

    fun permits(
        event: BlockMultiPlaceEvent,
        rules: BlockRules,
        creative: Boolean,
        onDenied: (Message) -> Unit,
    ): Boolean {
        val previous = event.replacedBlockStates.toList()
        val blocks = previous.map { it.block }
        val snapshot = snapshot(blocks, onDenied) ?: return false
        return when {
            itemUses.requiresVeto(event) -> {
                false
            }

            !creative && snapshot.marks.values.all { it == null } -> {
                if (isCompleteBed(event, blocks)) {
                    queue(event, rules, snapshot, previous, null)
                }

                true
            }

            !mayReplace(snapshot) || !isCompleteBed(event, blocks) -> {
                false
            }

            else -> {
                val mark = if (creative) newMark(event) else null
                queue(event, rules, snapshot, previous, mark)
                true
            }
        }
    }

    private fun snapshot(
        blocks: List<Block>,
        onDenied: (Message) -> Unit,
    ): BlockMarkBatchSnapshot? {
        if (blocks.any(pending::contains)) {
            return null
        }

        val read = batches.readBatch(blocks.map(Block::position))
        return when (read) {
            is BlockMarkBatchReadResult.Available -> {
                read.snapshot
            }

            is BlockMarkBatchReadResult.Rejected -> {
                if (read.reason == BlockMarkBatchRejection.UNAVAILABLE) {
                    onDenied(RulesMessages.markUnavailable())
                }

                null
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
        val structure = BedStructure.discover(event.blockPlaced) ?: return false
        return structure.parts.toSet() == blocks.toSet() && structure.isComplete()
    }

    private fun newMark(event: BlockMultiPlaceEvent): BlockMark =
        BlockMark(Material.WHITE_BED.key.key, BlockAttribution(event.player.uniqueId), UUID.randomUUID())

    private fun queue(
        event: BlockMultiPlaceEvent,
        rules: BlockRules,
        snapshot: BlockMarkBatchSnapshot,
        previous: List<BlockState>,
        mark: BlockMark?,
    ) {
        val placed = previous.map { BlockStateRestore(it, it.block.blockData) }
        val remaining = placed.toMutableList()
        val refund = if (mark == null) itemUses.refund(event) else null
        var rollbackReason: BlockMarkBatchRejection? = null
        var unresolvedTicks = 0
        pending.reserve(previous.map(BlockState::getBlock)) {
            if (event.isCancelled || !event.canBuild()) {
                return@reserve true
            }

            val reason = rollbackReason ?: rejection(placed, snapshot, rules, mark)
            if (reason == null) {
                refund?.committed(itemUses.refunds)
                return@reserve true
            }

            if (rollbackReason == null) {
                rollbackReason = reason
                if (refund != null) {
                    val reference = "Bed rollback ${refund.id} for ${event.player.uniqueId}"
                    messages.logger.warning("$reference at ${snapshot.marks.keys} ($reason).")
                }

                if (reason == BlockMarkBatchRejection.UNAVAILABLE && event.player.isConnected) {
                    messages.sendNotice(event.player, RulesMessages.markUnavailable())
                }
            }

            if (!selectRollbackTargets(placed, remaining, snapshot)) {
                unresolvedTicks++
                return@reserve finishUnresolved(snapshot, unresolvedTicks)
            }

            restore(remaining, reason.name) && (refund?.let(itemUses::enqueue) ?: true)
        }
    }

    private fun selectRollbackTargets(
        placed: List<BlockStateRestore>,
        remaining: MutableList<BlockStateRestore>,
        snapshot: BlockMarkBatchSnapshot,
    ): Boolean {
        val ownership = placed.associateWith { it.ownership(batches, snapshot) }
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

    private fun finishUnresolved(
        snapshot: BlockMarkBatchSnapshot,
        ticks: Int,
    ): Boolean {
        val exhausted = ticks >= RECOVERY_TICKS
        if (exhausted) {
            messages.logger.severe("Cannot establish bed ownership at ${snapshot.marks.keys}. Check both records.")
        }

        return exhausted
    }

    private fun rejection(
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
}

private const val RECOVERY_TICKS = 20

private enum class Ownership { ORIGINAL, REPLACED, UNKNOWN }

// A different bed can have identical BlockData. Recheck ownership on rollback retries too.
private fun BlockStateRestore.ownership(
    batches: BlockMarkBatches,
    snapshot: BlockMarkBatchSnapshot,
): Ownership {
    val position = previous.block.position()
    val read = batches.readBatch(listOf(position))
    val current = (read as? BlockMarkBatchReadResult.Available)?.snapshot ?: return Ownership.UNKNOWN
    val mark = current.marks[position]
    return if (mark != null && mark != snapshot.marks[position] && mark.materialKey == applied.material.key.key) {
        Ownership.REPLACED
    } else {
        Ownership.ORIGINAL
    }
}
