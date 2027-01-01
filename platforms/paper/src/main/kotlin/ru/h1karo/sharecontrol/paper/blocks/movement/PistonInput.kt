// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.movement

import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.PistonMoveReaction
import org.bukkit.block.TileState
import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.actions.PlanBlockMovement.BlockTransfer
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.marks.hasMultiplePositions
import ru.h1karo.sharecontrol.paper.blocks.movement.PistonMovementSafety.Decision
import ru.h1karo.sharecontrol.paper.blocks.position.chunkPosition
import ru.h1karo.sharecontrol.paper.blocks.position.isLoaded
import ru.h1karo.sharecontrol.paper.blocks.position.position

/** Capture one dispatch phase. Never reuse live geometry or marks from an earlier priority. */
internal class PistonInput(
    private val batches: BlockMarkBatches,
    private val pending: PendingBlockLookup,
    private val supports: PistonMovementSafety,
) {
    class Observation(
        val motion: PistonIntentBuilder,
        val affected: Set<Block>,
        val transfers: List<BlockTransfer>,
        val materials: Map<BlockPosition, String>,
        val snapshot: BlockMarkBatchSnapshot,
    )

    fun capture(
        base: Block,
        direction: BlockFace,
        extending: Boolean,
        blocks: List<Block>,
    ): Observation? {
        val facing = if (extending || blocks.isEmpty()) direction else direction.oppositeFace
        val head = base.getRelative(facing)
        val chunk = chunkPosition(base.position())
        val world = base.world

        fun available(block: Block): Boolean {
            val position = block.position()
            if (chunkPosition(position) != chunk) {
                return false
            }

            return position.y in world.minHeight until world.maxHeight && !pending.contains(position)
        }

        if (!world.isLoaded(chunk) || !available(head) || !available(base)) {
            return null
        }

        val motion = PistonIntentBuilder(base = base, head = head, facing = facing, extending = extending)
        val payload = collectTransfers(direction, blocks, base, head, ::available)
        return payload?.let { observe(base, blocks, it, motion) }
    }

    private fun observe(
        base: Block,
        blocks: List<Block>,
        payload: Payload,
        motion: PistonIntentBuilder,
    ): Observation? {
        val (affected, transfers) = payload
        val materials = affected.associate { it.position() to it.type.key.key }
        val read = batches.readBatch(materials.keys.toList()) as? BlockMarkBatchReadResult.Available ?: return null
        val marks = read.snapshot.marks
        val marked = marks.values.any { it != null }
        val decision = supports.evaluateMovement(blocks, affected, base, marked)
        return if (decision == Decision.ALLOW) {
            Observation(motion, affected, transfers, materials, read.snapshot)
        } else {
            null
        }
    }

    private fun collectTransfers(
        direction: BlockFace,
        blocks: List<Block>,
        base: Block,
        head: Block,
        available: (Block) -> Boolean,
    ): Payload? {
        val affected = linkedSetOf(base, head)
        val transfers = mutableListOf<BlockTransfer>()
        for (source in blocks) {
            val invalidSource = !available(source) || source == base || source.type.isAir
            val stationary = invalidSource || source.pistonMoveReaction == PistonMoveReaction.BREAK
            val target = if (stationary) null else source.getRelative(direction)
            val invalidTarget = target != null && (!available(target) || target == base)
            if (invalidSource || invalidTarget) {
                return null
            }

            if (target != null) {
                affected += target
            }

            affected += source
            val supported = source.state !is TileState && !source.blockData.hasMultiplePositions()
            transfers += BlockTransfer(source = source.position(), target = target?.position(), supported = supported)
        }

        return Payload(affected, transfers)
    }

    private data class Payload(
        val affected: Set<Block>,
        val transfers: List<BlockTransfer>,
    )
}
