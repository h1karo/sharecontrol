// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.movement

import io.papermc.paper.block.MovingPiston
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Piston
import org.bukkit.block.data.type.PistonHead
import org.bukkit.block.data.type.TechnicalPiston
import ru.h1karo.sharecontrol.core.blocks.actions.PlanBlockMovement.BlockMovement
import ru.h1karo.sharecontrol.core.blocks.actions.PlanBlockMovement.BlockTransfer
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementIntent
import ru.h1karo.sharecontrol.paper.blocks.position.position

internal class PistonIntentBuilder(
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

        val original =
            before.mapValues { (position, data) -> MovementIntent.State(data, movement.snapshot.marks[position]) }
        val result = after.mapValues { (position, data) -> MovementIntent.State(data, movement.result[position]) }
        return MovementIntent(before = original, after = result)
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
