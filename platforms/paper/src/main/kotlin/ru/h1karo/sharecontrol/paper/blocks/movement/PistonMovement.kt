// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.movement

import org.bukkit.block.Block
import org.bukkit.block.PistonMoveReaction
import org.bukkit.block.TileState
import org.bukkit.event.block.BlockPistonEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import ru.h1karo.sharecontrol.core.blocks.actions.PlanBlockMovement
import ru.h1karo.sharecontrol.core.blocks.actions.PlanBlockMovement.BlockTransfer
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.marks.hasMultiplePositions
import ru.h1karo.sharecontrol.paper.blocks.movement.PistonMovementSafety.Decision
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementIntent
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementJournal
import ru.h1karo.sharecontrol.paper.blocks.position.chunkPosition
import ru.h1karo.sharecontrol.paper.blocks.position.isLoaded
import ru.h1karo.sharecontrol.paper.blocks.position.position
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import java.util.IdentityHashMap
import java.util.logging.Level
import java.util.logging.Logger

internal class PistonMovement(
    private val batches: BlockMarkBatches,
    private val pending: PendingBlockLookup,
    private val journal: MovementJournal,
    private val settings: PluginSettings,
    private val logger: Logger,
) {
    private val supports = PistonMovementSafety(batches, pending)
    private val attempts = IdentityHashMap<BlockPistonEvent, MovementIntent>()

    fun extending(
        base: Block,
        head: Block,
    ): Boolean {
        val chunk = chunkPosition(base.position())
        if (chunkPosition(head.position()) != chunk || !base.world.isLoaded(chunk)) {
            return false
        }

        return journal.extending(base = base.position(), head = head.position(), baseData = base.blockData.asString)
    }

    fun capture(
        event: BlockPistonEvent,
        blocks: List<Block>,
    ) {
        val intent = plan(event, blocks)
        if (intent == null) {
            event.isCancelled = true
        } else {
            attempts[event] = intent
        }
    }

    fun finish(
        event: BlockPistonEvent,
        blocks: List<Block>,
    ) {
        val intent = attempts.remove(event)
        if (event.isCancelled) {
            return
        }

        val current = if (intent == null) null else plan(event, blocks)
        if (intent == null || current != intent) {
            event.isCancelled = true
            return
        }

        val marked = intent.before.values.any { it.mark != null }
        if (marked) {
            try {
                journal.begin(event.block.chunk, intent)
            } catch (_: MovementJournal.BeginFailure) {
                event.isCancelled = true
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun plan(
        event: BlockPistonEvent,
        blocks: List<Block>,
    ): MovementIntent? =
        try {
            val extending = event is BlockPistonExtendEvent
            val facing = if (extending || blocks.isEmpty()) event.direction else event.direction.oppositeFace
            val base = event.block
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
            val (affected, transfers) =
                collectTransfers(event, blocks, base = base, head = head, available = ::available) ?: return null
            val materials = affected.associate { it.position() to it.type.key.key }
            val read = batches.readBatch(materials.keys.toList()) as? BlockMarkBatchReadResult.Available ?: return null

            // The server can recompute connections, remove water or start a fall during animation.
            val marks = read.snapshot.marks
            val marked = marks.values.any { it != null }
            val decision = supports.evaluateMovement(blocks, affected, base, marked)
            if (decision == Decision.DENY) {
                return null
            }

            val rules = settings.current.worlds.resolve(world.name)
            val movement = PlanBlockMovement.decide(read.snapshot, materials, transfers, rules) ?: return null
            motion.intent(affected, transfers, movement)
        } catch (failure: RuntimeException) {
            logger.log(Level.WARNING, "Cannot validate piston at ${event.block.location}.", failure)
            null
        }

    // A sticky head can disappear without a retract event. Check its supports before physics.
    fun evaluateHead(
        base: Block,
        head: Block,
    ): Decision = supports.evaluateNeighbors(head, setOf(base, head), marked = false)

    private fun collectTransfers(
        event: BlockPistonEvent,
        blocks: List<Block>,
        base: Block,
        head: Block,
        available: (Block) -> Boolean,
    ): Payload? {
        val affected = linkedSetOf(base, head)
        val transfers = mutableListOf<BlockTransfer>()
        for (source in blocks) {
            val invalidSource = !available(source) || source == event.block || source.type.isAir
            val stationary = invalidSource || source.pistonMoveReaction == PistonMoveReaction.BREAK
            val target = if (stationary) null else source.getRelative(event.direction)
            val invalidTarget = target != null && (!available(target) || target == event.block)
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
