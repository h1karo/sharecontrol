// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions

import org.bukkit.Material
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionAction

internal class ItemActionsTest {
    @Test
    fun throwingSpawningAndPlacingEggsUseIndependentActions() {
        for (egg in listOf(Material.EGG, Material.BLUE_EGG, Material.BROWN_EGG)) {
            assertEquals(ProductionAction.PROJECTILE, itemAction(egg))
        }

        for (egg in listOf(Material.SNIFFER_EGG, Material.TURTLE_EGG, Material.DRAGON_EGG)) {
            assertEquals(ProductionAction.ITEM, itemAction(egg))
        }

        assertEquals(ProductionAction.SPAWN, itemAction(Material.COW_SPAWN_EGG))
    }
}
