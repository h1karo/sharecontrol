// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production.items

import org.bukkit.Material
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionAction
import ru.h1karo.sharecontrol.paper.event.restrictions.production.isSpawnEgg

internal fun itemAction(material: Material): ProductionAction =
    when {
        material.name.endsWith("BUCKET") -> ProductionAction.BUCKET
        material == Material.BONE_MEAL -> ProductionAction.FERTILIZE
        material == Material.FISHING_ROD -> ProductionAction.FISH
        material == Material.SHEARS -> ProductionAction.SHEAR
        material == Material.LEAD -> ProductionAction.INTERACT
        material.isSpawnEgg() || material in spawnItems -> ProductionAction.SPAWN
        material.name.endsWith("BOAT") || material.name.endsWith("RAFT") -> ProductionAction.SPAWN
        material.name.endsWith("MINECART") -> ProductionAction.SPAWN
        material in projectiles -> ProductionAction.PROJECTILE
        else -> ProductionAction.ITEM
    }

private val spawnItems =
    setOf(Material.ARMOR_STAND, Material.ITEM_FRAME, Material.GLOW_ITEM_FRAME, Material.PAINTING, Material.END_CRYSTAL)

private val projectiles =
    setOf(
        Material.BOW,
        Material.CROSSBOW,
        Material.TRIDENT,
        Material.EGG,
        Material.BLUE_EGG,
        Material.BROWN_EGG,
        Material.SNOWBALL,
        Material.ENDER_PEARL,
        Material.EXPERIENCE_BOTTLE,
        Material.SPLASH_POTION,
        Material.LINGERING_POTION,
        Material.FIREWORK_ROCKET,
        Material.WIND_CHARGE,
    )
