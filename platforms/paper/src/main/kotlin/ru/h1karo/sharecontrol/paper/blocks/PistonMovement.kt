// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import io.papermc.paper.block.MovingPiston
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.PistonMoveReaction
import org.bukkit.block.TileState
import org.bukkit.block.data.type.Piston
import org.bukkit.block.data.type.PistonHead
import org.bukkit.block.data.type.TechnicalPiston
import org.bukkit.event.block.BlockPistonEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.BlockMovement
import ru.h1karo.sharecontrol.core.blocks.BlockTransfer
import ru.h1karo.sharecontrol.core.blocks.PlanBlockMovement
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
    private val attempts = IdentityHashMap<BlockPistonEvent, MovementIntent>()

    fun extending(
        base: Block,
        head: Block,
    ): Boolean {
        val chunk = chunkPosition(base.position())
        if (chunkPosition(head.position()) != chunk || !base.world.isChunkLoaded(chunk.x, chunk.z)) {
            return false
        }

        return journal.extending(base.position(), head.position(), base.blockData.asString)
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

        if (intent == null || plan(event, blocks) != intent) {
            event.isCancelled = true
            return
        }

        val marked = intent.before.values.any { it.mark != null }
        if (marked && !journal.begin(event.block.chunk, intent)) {
            event.isCancelled = true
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
            val available = { block: Block ->
                val position = block.position()
                chunkPosition(position) == chunk && position.y in world.minHeight until world.maxHeight &&
                    !pending.contains(position)
            }
            if (!world.isChunkLoaded(chunk.x, chunk.z) || !available(head) || !available(base)) {
                return null
            }

            val motion = PistonMotion(base, head, facing, extending)
            val affected = linkedSetOf(base, head)
            val transfers = collectTransfers(event, blocks, affected, available) ?: return null
            val materials = affected.associate { it.position() to it.type.key.key }
            val read = batches.readBatch(materials.keys.toList()) as? BlockMarkBatchReadResult.Available ?: return null
            // The server can recompute connections, remove water or start a fall during animation.
            val marks = read.snapshot.marks
            val marked = marks.values.any { it != null }
            if (marked && blocks.any { !stablePayload(it) }) {
                return null
            }

            val rules = settings.current.resolve(world.name)
            val movement = PlanBlockMovement.decide(read.snapshot, materials, transfers, rules) ?: return null
            motion.intent(affected, transfers, movement)
        } catch (failure: RuntimeException) {
            logger.log(Level.WARNING, "Cannot validate piston at ${event.block.location}.", failure)
            null
        }

    private fun stablePayload(block: Block): Boolean {
        // Paper pays for break-only entries before a deferred mark write can succeed.
        return block.pistonMoveReaction != PistonMoveReaction.BREAK &&
            block.type.isSolid && !block.type.hasGravity() && '[' !in block.blockData.asString
    }

    private fun collectTransfers(
        event: BlockPistonEvent,
        blocks: List<Block>,
        affected: MutableSet<Block>,
        available: (Block) -> Boolean,
    ): List<BlockTransfer>? =
        blocks.map { source ->
            if (!available(source) || source == event.block || source.type.isAir) {
                return null
            }

            val breaks = source.pistonMoveReaction == PistonMoveReaction.BREAK
            val target = if (breaks) null else source.getRelative(event.direction)
            if (target != null) {
                if (!available(target) || target == event.block) {
                    return null
                }

                affected += target
            }

            affected += source
            val supported = source.state !is TileState && !source.blockData.hasMultiplePositions()
            BlockTransfer(source.position(), target?.position(), supported)
        }
}

private class PistonMotion(
    private val base: Block,
    private val head: Block,
    private val facing: BlockFace,
    private val extending: Boolean,
) {
    fun intent(
        affected: Set<Block>,
        transfers: List<BlockTransfer>,
        movement: BlockMovement,
    ): MovementIntent? {
        val piston = (base.blockData as? Piston) ?: (base.state as? MovingPiston)?.movingBlock as? Piston
        val sources = transfers.mapTo(mutableSetOf()) { it.source }
        val invalidDestination =
            affected.any {
                when {
                    it == base -> false
                    !extending && it == head -> !it.type.isAir && it.type != Material.PISTON_HEAD
                    else -> it.position() !in sources && !it.type.isAir
                }
            }
        if (invalidDestination || piston == null || piston.facing != facing) {
            return null
        }

        return snapshots(affected, transfers, movement, piston)
    }

    private fun snapshots(
        affected: Set<Block>,
        transfers: List<BlockTransfer>,
        movement: BlockMovement,
        piston: Piston,
    ): MovementIntent {
        val before = affected.associate { it.position() to it.blockData.asString }.toMutableMap()
        val after = before.keys.associateWith { "minecraft:air" }.toMutableMap()
        val headData = headData(piston)
        // A sticky pull arrives after Paper has replaced the base and removed the head.
        piston.isExtended = !extending
        before[base.position()] = piston.asString
        if (!extending) {
            before[head.position()] = headData
        }

        piston.isExtended = extending
        after[base.position()] = piston.asString
        if (extending) {
            after[head.position()] = headData
        }

        for ((source, target) in transfers) {
            if (target != null) {
                after[target] = before.getValue(source)
            }
        }

        return MovementIntent(
            before.mapValues { (position, data) -> MovementState(data, movement.snapshot.marks[position]) },
            after.mapValues { (position, data) -> MovementState(data, movement.result[position]) },
        )
    }

    private fun headData(piston: Piston): String {
        val data = Material.PISTON_HEAD.createBlockData() as PistonHead
        data.facing = facing
        if (piston.material == Material.STICKY_PISTON) {
            data.type = TechnicalPiston.Type.STICKY
        }

        return data.asString
    }
}
