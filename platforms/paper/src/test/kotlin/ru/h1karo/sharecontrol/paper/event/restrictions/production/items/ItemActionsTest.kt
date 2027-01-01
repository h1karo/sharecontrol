// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production.items

import org.bukkit.Material
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionAction

internal class ItemActionsTest {
    @Test
    fun blockInputUsesTheTargetAction() {
        for (stack in listOf(Material.WATER_BUCKET, Material.COW_SPAWN_EGG, Material.SHEARS, Material.BONE_MEAL)) {
            assertEquals(ProductionAction.ITEM, directAction(Material.DECORATED_POT, stack))
        }

        assertEquals(ProductionAction.BUCKET, directAction(Material.CAULDRON, Material.WATER_BUCKET))
        assertEquals(ProductionAction.SHEAR, directAction(Material.PUMPKIN, Material.SHEARS))
        assertEquals(ProductionAction.SPAWN, directAction(Material.SPAWNER, Material.COW_SPAWN_EGG))
        assertEquals(null, directAction(Material.STONE, Material.WATER_BUCKET))
    }

    @Test
    fun specializedTargetsAlsoAcceptOrdinaryInputsWithoutReclassifyingOtherTools() {
        for (target in listOf(Material.BEE_NEST, Material.TRIAL_SPAWNER, Material.WATER_CAULDRON)) {
            assertEquals(ProductionAction.ITEM, directAction(target, Material.GLASS_BOTTLE))
            assertEquals(null, directAction(target, Material.FISHING_ROD))
        }

        assertEquals(null, directAction(Material.SPAWNER, Material.ARMOR_STAND))
        assertEquals(ProductionAction.FERTILIZE, itemAction(Material.BONE_MEAL))
        assertEquals(ProductionAction.FISH, itemAction(Material.FISHING_ROD))
        assertEquals(ProductionAction.INTERACT, itemAction(Material.LEAD))
        assertEquals(ProductionAction.SHEAR, itemAction(Material.SHEARS))
    }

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
