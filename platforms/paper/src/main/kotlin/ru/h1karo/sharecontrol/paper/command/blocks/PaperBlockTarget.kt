// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.blocks

import org.bukkit.FluidCollisionMode
import org.bukkit.Tag
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.paper.blocks.position.position

internal class PaperBlockTarget(
    private val sender: CommandSender,
) {
    fun resolve(): BlockCommandTarget {
        if (sender !is Player) {
            return BlockCommandTarget.NoPlayer
        }

        val block = sender.getTargetBlockExact(BLOCK_COMMAND_REACH, FluidCollisionMode.NEVER)
        val material = block?.type
        return if (block == null || material == null || material.isAir) {
            BlockCommandTarget.NoBlock
        } else {
            BlockCommandTarget.Found(
                position = block.position(),
                worldName = block.world.name,
                materialKey = material.key.key,
                actorName = sender.name,
                actor = BlockAttribution(sender.uniqueId),
                isOre = material.isVanillaOre() || Tag.ORES.isTagged(material),
            )
        }
    }

    private companion object {
        const val BLOCK_COMMAND_REACH = 5
    }
}
