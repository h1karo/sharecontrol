// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions

import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.EndPortalFrame
import org.bukkit.inventory.InventoryHolder

private const val FRAME_DISTANCE = 2
private const val CHUNK_SHIFT = 4
private val offsets = -1..1
private val sides = listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)

// These changes happen in item use, even when secondary use bypasses block activation.
internal fun ProductionOrigins.canUseOn(
    block: Block,
    items: List<Material>,
): Boolean =
    when {
        block.type == Material.SPAWNER && items.any { it.name.endsWith("_SPAWN_EGG") } -> ordinary(block)
        block.type == Material.END_PORTAL_FRAME && Material.ENDER_EYE in items -> ordinary(block) && safePortal(block)
        else -> true
    }

private fun ProductionOrigins.safePortal(frame: Block): Boolean {
    val data = frame.blockData as EndPortalFrame
    if (data.hasEye()) {
        return true
    }

    val inward = data.facing
    val middle = frame.getRelative(inward, FRAME_DISTANCE)
    return offsets.all { offset ->
        val center = middle.along(inward, offset)
        !center.completesRing(frame) || safeInterior(center)
    }
}

// Treat an unreadable frame as a possible match. Never load a chunk to authorize the eye.
private fun Block.completesRing(last: Block): Boolean =
    sides.all { outward ->
        val edge = getRelative(outward, FRAME_DISTANCE)
        offsets.all { offset ->
            val part = edge.along(outward, offset)
            part == last || !part.loaded() || part.matchesFrame(outward.oppositeFace)
        }
    }

private fun Block.matchesFrame(inward: BlockFace): Boolean {
    val frame = blockData as? EndPortalFrame ?: return false
    return frame.hasEye() && frame.facing == inward
}

private fun ProductionOrigins.safeInterior(center: Block): Boolean =
    offsets.all { x ->
        offsets.all { z ->
            val block = center.getRelative(x, 0, z)
            block.loaded() && ordinary(block)
        }
    }

private fun Block.along(
    normal: BlockFace,
    distance: Int,
): Block = getRelative(-normal.modZ * distance, 0, normal.modX * distance)

private fun Block.loaded(): Boolean = world.isChunkLoaded(x shr CHUNK_SHIFT, z shr CHUNK_SHIFT)

internal fun Block.opensMenu(): Boolean = type in menus || getState(false) is InventoryHolder

private val menus =
    setOf(
        Material.LECTERN,
        Material.CRAFTER,
        Material.ENDER_CHEST,
        Material.CRAFTING_TABLE,
        Material.SMITHING_TABLE,
        Material.CARTOGRAPHY_TABLE,
        Material.ENCHANTING_TABLE,
        Material.ANVIL,
        Material.CHIPPED_ANVIL,
        Material.DAMAGED_ANVIL,
        Material.GRINDSTONE,
        Material.STONECUTTER,
        Material.LOOM,
    )
