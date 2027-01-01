// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production.items

import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.EndPortalFrame
import ru.h1karo.sharecontrol.core.restrictions.interaction.MachineProduction
import ru.h1karo.sharecontrol.core.restrictions.interaction.MachineProduction.ALLOW
import ru.h1karo.sharecontrol.core.restrictions.interaction.MachineProduction.UNAVAILABLE
import ru.h1karo.sharecontrol.paper.blocks.position.isBlockChunkLoaded
import ru.h1karo.sharecontrol.paper.event.restrictions.production.ProductionOrigins
import ru.h1karo.sharecontrol.paper.event.restrictions.production.isSpawnEgg

private const val FRAME_DISTANCE = 2
private val offsets = -1..1
private val sides = listOf(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST)

// These changes happen in item use, even when secondary use bypasses block activation.
internal fun ProductionOrigins.readItemTargetAndReportFailure(
    block: Block,
    items: List<Material>,
): MachineProduction =
    when {
        block.type == Material.SPAWNER && items.any { it.isSpawnEgg() } -> readAndReportFailure(block)
        block.type == Material.END_PORTAL_FRAME && Material.ENDER_EYE in items -> readPortalAndReportFailure(block)
        else -> ALLOW
    }

private fun ProductionOrigins.readPortalAndReportFailure(frame: Block): MachineProduction {
    val result = readAndReportFailure(frame)
    if (result != ALLOW) {
        return result
    }

    val data = frame.blockData as EndPortalFrame
    return if (data.hasEye()) ALLOW else readRingsAndReportFailure(frame, data.facing)
}

private fun ProductionOrigins.readRingsAndReportFailure(
    frame: Block,
    inward: BlockFace,
): MachineProduction {
    val middle = frame.getRelative(inward, FRAME_DISTANCE)
    for (offset in offsets) {
        val center = middle.along(inward, offset)
        if (center.completesRing(frame)) {
            val interior = readInteriorAndReportFailure(center)
            if (interior != ALLOW) {
                return interior
            }
        }
    }

    return ALLOW
}

// Treat an unreadable frame as a possible match. Never load a chunk to authorize the eye.
private fun Block.completesRing(last: Block): Boolean =
    sides.all { outward ->
        val edge = getRelative(outward, FRAME_DISTANCE)
        offsets.all { offset ->
            val part = edge.along(outward, offset)
            part == last || !part.isBlockChunkLoaded() || part.matchesFrame(outward.oppositeFace)
        }
    }

private fun Block.matchesFrame(inward: BlockFace): Boolean {
    val frame = blockData as? EndPortalFrame ?: return false
    return frame.hasEye() && frame.facing == inward
}

private fun ProductionOrigins.readInteriorAndReportFailure(center: Block): MachineProduction {
    for (x in offsets) {
        for (z in offsets) {
            val block = center.getRelative(x, 0, z)
            val result = if (block.isBlockChunkLoaded()) readAndReportFailure(block) else UNAVAILABLE
            if (result != ALLOW) {
                return result
            }
        }
    }

    return ALLOW
}

private fun Block.along(
    normal: BlockFace,
    distance: Int,
): Block = getRelative(-normal.modZ * distance, 0, normal.modX * distance)
