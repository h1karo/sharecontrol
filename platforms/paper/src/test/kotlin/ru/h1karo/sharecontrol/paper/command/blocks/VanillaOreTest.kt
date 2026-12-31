// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.blocks

import org.bukkit.Material
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class VanillaOreTest {
    @Test
    fun recognizesVanillaOreWithoutServerTags() {
        val ores =
            listOf(
                Material.GOLD_ORE,
                Material.DEEPSLATE_DIAMOND_ORE,
                Material.NETHER_GOLD_ORE,
                Material.NETHER_QUARTZ_ORE,
                Material.ANCIENT_DEBRIS,
            )
        for (ore in ores) {
            assertTrue(ore.isVanillaOre(), ore.name)
        }

        assertFalse(Material.CHEST.isVanillaOre())
        assertFalse(Material.RAW_GOLD_BLOCK.isVanillaOre())
    }
}
