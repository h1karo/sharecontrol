// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.event.block.BlockMultiPlaceEvent
import ru.h1karo.sharecontrol.core.blocks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatchChange
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatchRejection
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatchWriteResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.BlockRules
import ru.h1karo.sharecontrol.core.blocks.CommitBlockMarkBatch
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.paper.worldpolicy.RulesMessages
import java.util.UUID

/** Uses the full set of replacement states captured by Paper's placement transaction. */
internal class MultipartBlockPlacement(
    private val batches: BlockMarkBatches,
    private val pending: PendingBlockChanges,
    private val restore: RestoreBlockStates,
    private val refunds: BedRefunds,
    private val messages: BlockEventMessages,
) {
    private val commit = CommitBlockMarkBatch(batches)
    private val captures = mutableMapOf<BlockMultiPlaceEvent, BedPlacementRefund>()
    private val itemUses = mutableMapOf<UUID, BedPlacementRefund>()

    fun captureItem(event: BlockMultiPlaceEvent) {
        BedPlacementRefund.capture(event)?.let { captures[event] = it }
    }

    fun finishDispatch(event: BlockMultiPlaceEvent) {
        val refund = captures.remove(event) ?: return
        if (!event.isCancelled && event.canBuild() && refund.expectsDebit()) {
            itemUses[event.player.uniqueId] = refund
        }
    }

    fun confirmItemUse(playerId: UUID) {
        itemUses.remove(playerId)?.observeItemUse()
    }

    fun forgetIncompleteItemUses() {
        itemUses.clear()
    }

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
            !creative && snapshot.marks.values.all { it == null } -> {
                true
            }

            !mayReplace(snapshot) || !isCompleteBed(event, blocks) -> {
                false
            }

            else -> {
                val mark = if (creative) newMark(event) else null
                queue(event, rules, snapshot, previous, mark)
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
    ): Boolean {
        val placed = previous.map { BlockStateRestore(it, it.block.blockData) }
        val remaining = placed.toMutableList()
        val refund = if (mark == null) captures[event] else null
        var rollbackReason: BlockMarkBatchRejection? = null
        return pending.add(previous.map(BlockState::getBlock)) {
            if (event.isCancelled || !event.canBuild()) {
                return@add true
            }

            val reason = rollbackReason ?: rejection(placed, snapshot, rules, mark) ?: return@add true
            if (rollbackReason == null) {
                rollbackReason = reason
                if (reason == BlockMarkBatchRejection.UNAVAILABLE && event.player.isConnected) {
                    messages.sendNotice(event.player, RulesMessages.markUnavailable())
                }
            }

            remaining.removeAll { it.hasNewerMark(batches, snapshot) }
            restore(remaining, reason.name) && (refund?.enqueueIfConsumed(refunds) ?: true)
        }
    }

    private fun rejection(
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

// A different bed can have identical BlockData. Recheck ownership on rollback retries too.
private fun BlockStateRestore.hasNewerMark(
    batches: BlockMarkBatches,
    snapshot: BlockMarkBatchSnapshot,
): Boolean {
    val position = previous.block.position()
    val read = batches.readBatch(listOf(position))
    val current = (read as? BlockMarkBatchReadResult.Available)?.snapshot ?: return false
    val mark = current.marks[position]
    return mark != null && mark != snapshot.marks[position] && mark.materialKey == applied.material.key.key
}
