// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.movement

import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.PistonMoveReaction
import org.bukkit.block.data.Directional
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial
import ru.h1karo.sharecontrol.paper.blocks.changes.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.marks.hasMultiplePositions
import ru.h1karo.sharecontrol.paper.blocks.position.isBlockChunkLoaded
import ru.h1karo.sharecontrol.paper.blocks.position.position

internal class PistonMovementSafety(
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
