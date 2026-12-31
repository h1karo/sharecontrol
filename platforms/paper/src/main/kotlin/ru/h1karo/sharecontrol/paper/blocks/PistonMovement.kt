// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import io.papermc.paper.block.MovingPiston
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.PistonMoveReaction
import org.bukkit.block.TileState
import org.bukkit.block.data.Directional
import org.bukkit.block.data.type.Piston
import org.bukkit.block.data.type.PistonHead
import org.bukkit.block.data.type.TechnicalPiston
import org.bukkit.event.block.BlockPistonEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import ru.h1karo.sharecontrol.core.blocks.actions.PlanBlockMovement
import ru.h1karo.sharecontrol.core.blocks.actions.PlanBlockMovement.BlockMovement
import ru.h1karo.sharecontrol.core.blocks.actions.PlanBlockMovement.BlockTransfer
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial
import ru.h1karo.sharecontrol.paper.blocks.changes.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.marks.hasMultiplePositions
import ru.h1karo.sharecontrol.paper.blocks.position.chunkPosition
import ru.h1karo.sharecontrol.paper.blocks.position.isBlockChunkLoaded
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
    private val supports = PistonSupports(batches, pending)
    private val attempts = IdentityHashMap<BlockPistonEvent, MovementIntent>()

    fun extending(
        base: Block,
        head: Block,
    ): Boolean {
        val chunk = chunkPosition(base.position())
        if (chunkPosition(head.position()) != chunk || !base.world.isLoaded(chunk)) {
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
                val local = chunkPosition(position) == chunk && position.y in world.minHeight until world.maxHeight
                local && !pending.contains(position)
            }
            if (!world.isLoaded(chunk) || !available(head) || !available(base)) {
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
            if (!supports.safeMovement(blocks, affected, base, marked)) {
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
    fun safeHead(
        base: Block,
        head: Block,
    ): Boolean = supports.safeNeighbors(head, setOf(base, head), marked = false)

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

private class PistonSupports(
    private val batches: BlockMarkBatches,
    private val pending: PendingBlockLookup,
) {
    fun safeMovement(
        blocks: List<Block>,
        affected: Set<Block>,
        base: Block,
        marked: Boolean,
    ): Boolean {
        if (marked && blocks.any { !verifiedPayload(it) }) {
            return false
        }

        // A disappearing support can drop a torch and a new solid neighbor can break a cactus.
        // Neither the attachment nor the cactus needs to appear in the event list.
        return affected.all { it == base || safeNeighbors(it, affected, marked) }
    }

    fun safeNeighbors(
        source: Block,
        affected: Set<Block>,
        marked: Boolean,
    ): Boolean {
        val world = source.world
        return faces.all { face ->
            val x = source.x + face.modX
            val y = source.y + face.modY
            val z = source.z + face.modZ
            when {
                y !in world.minHeight until world.maxHeight -> true
                !world.isBlockChunkLoaded(x, z) -> false
                else -> safeNeighbor(world.getBlockAt(x, y, z), face, affected, marked)
            }
        }
    }

    private fun safeNeighbor(
        neighbor: Block,
        face: BlockFace,
        affected: Set<Block>,
        marked: Boolean,
    ): Boolean =
        when {
            neighbor in affected || neighbor.type.isAir || neighbor.type in actuators -> true
            stableNeighbor(neighbor) || supportedElsewhere(neighbor, face) -> true
            marked || pending.contains(neighbor.position()) || neighbor.blockData.hasMultiplePositions() -> false
            else -> unmarked(neighbor)
        }

    // Even an ordinary support must not break a protected or unreadable attachment.
    private fun unmarked(neighbor: Block): Boolean {
        val position = neighbor.position()
        val read = batches.readBatch(listOf(position)) as? BlockMarkBatchReadResult.Available ?: return false
        return read.snapshot.marks.getValue(position) == null
    }

    private fun supportedElsewhere(
        neighbor: Block,
        face: BlockFace,
    ): Boolean =
        when (neighbor.type) {
            Material.TORCH, Material.SOUL_TORCH, Material.REDSTONE_TORCH -> {
                face != BlockFace.UP
            }

            Material.WALL_TORCH, Material.SOUL_WALL_TORCH, Material.REDSTONE_WALL_TORCH -> {
                (neighbor.blockData as Directional).facing != face
            }

            else -> {
                false
            }
        }

    private fun verifiedPayload(block: Block): Boolean {
        // Even a property-free block such as a sponge can change material during the move.
        val material = CreativeBlockMaterial.findByKey(block.type.key.key)
        return block.type == Material.DIRT || material?.multipart == false
    }

    private fun stableNeighbor(block: Block): Boolean {
        val solid = block.pistonMoveReaction != PistonMoveReaction.BREAK && block.type.isSolid
        return solid && !block.type.hasGravity() && '[' !in block.blockData.asString
    }

    private companion object {
        val faces = BlockFace.entries.filter { it.isCartesian }
        val actuators = setOf(Material.PISTON, Material.STICKY_PISTON, Material.PISTON_HEAD, Material.MOVING_PISTON)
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
