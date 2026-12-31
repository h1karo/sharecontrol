// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds

import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.data.type.Bed
import java.util.Collections

internal class BedStructure private constructor(
    val parts: List<Block>,
    private val firstPart: Bed,
) {
    val counterpart: Block
        get() = parts[1]

    fun isComplete(): Boolean {
        val otherPart = counterpart.blockData as? Bed ?: return false
        val aligned = otherPart.material == firstPart.material && otherPart.facing == firstPart.facing
        return aligned && otherPart.part != firstPart.part
    }

    companion object {
        fun find(block: Block): BedStructure? {
            if (block.type != Material.WHITE_BED) {
                return null
            }

            val data = block.blockData as Bed
            val direction = if (data.part == Bed.Part.FOOT) data.facing else data.facing.oppositeFace
            val pair = listOf(block, block.getRelative(direction))
            return BedStructure(Collections.unmodifiableList(pair), data)
        }
    }
}
