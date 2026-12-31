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
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.marks.hasMultiplePositions
import ru.h1karo.sharecontrol.paper.blocks.position.isBlockChunkLoaded
import ru.h1karo.sharecontrol.paper.blocks.position.position

internal class PistonMovementSafety(
    private val batches: BlockMarkBatches,
    private val pending: PendingBlockLookup,
) {
    enum class Decision {
        ALLOW,
        DENY,
    }

    fun evaluateMovement(
        blocks: List<Block>,
        affected: Set<Block>,
        base: Block,
        marked: Boolean,
    ): Decision {
        val unsupported = marked && blocks.any { !verifiedPayload(it) }
        return if (unsupported) Decision.DENY else evaluateSupports(affected, base, marked)
    }

    private fun evaluateSupports(
        affected: Set<Block>,
        base: Block,
        marked: Boolean,
    ): Decision {
        // A disappearing support can drop a torch and a new solid neighbor can break a cactus.
        // Neither the attachment nor the cactus needs to appear in the event list.
        for (source in affected) {
            if (source == base) {
                continue
            }

            val decision = evaluateNeighbors(source, affected, marked)
            if (decision == Decision.DENY) {
                return decision
            }
        }

        return Decision.ALLOW
    }

    fun evaluateNeighbors(
        source: Block,
        affected: Set<Block>,
        marked: Boolean,
    ): Decision {
        val world = source.world
        for (face in faces) {
            val x = source.x + face.modX
            val y = source.y + face.modY
            val z = source.z + face.modZ
            if (y !in world.minHeight until world.maxHeight) {
                continue
            }

            val decision =
                if (world.isBlockChunkLoaded(x, z)) {
                    evaluateNeighbor(world.getBlockAt(x, y, z), face, affected, marked)
                } else {
                    Decision.DENY
                }
            if (decision == Decision.DENY) {
                return decision
            }
        }

        return Decision.ALLOW
    }

    private fun evaluateNeighbor(
        neighbor: Block,
        face: BlockFace,
        affected: Set<Block>,
        marked: Boolean,
    ): Decision =
        when {
            neighbor in affected || neighbor.type.isAir || neighbor.type in actuators -> Decision.ALLOW
            stableNeighbor(neighbor) || supportedElsewhere(neighbor, face) -> Decision.ALLOW
            marked || pending.contains(neighbor.position()) -> Decision.DENY
            neighbor.blockData.hasMultiplePositions() -> Decision.DENY
            else -> readAttachment(neighbor)
        }

    // Even an ordinary support must not break a protected or unreadable attachment.
    private fun readAttachment(neighbor: Block): Decision {
        val position = neighbor.position()
        val read = batches.readBatch(listOf(position)) as? BlockMarkBatchReadResult.Available ?: return Decision.DENY
        return if (read.snapshot.marks.getValue(position) == null) Decision.ALLOW else Decision.DENY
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
