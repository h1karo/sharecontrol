// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production.items

import org.bukkit.Material
import org.bukkit.Tag
import org.bukkit.block.Block
import org.bukkit.block.data.Ageable
import org.bukkit.block.data.Levelled
import org.bukkit.block.data.type.CaveVinesPlant
import org.bukkit.block.data.type.Jukebox
import org.bukkit.block.data.type.Lectern
import org.bukkit.block.data.type.RespawnAnchor
import org.bukkit.event.player.PlayerInteractEvent
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionAction

internal fun itemAction(material: Material): ProductionAction =
    when {
        material.name.endsWith("BUCKET") -> ProductionAction.BUCKET
        material == Material.BONE_MEAL -> ProductionAction.FERTILIZE
        material == Material.FISHING_ROD -> ProductionAction.FISH
        material == Material.SHEARS -> ProductionAction.SHEAR
        material == Material.LEAD -> ProductionAction.INTERACT
        material.name.endsWith("_SPAWN_EGG") || material in spawnItems -> ProductionAction.SPAWN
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

internal fun Block.activation(
    event: PlayerInteractEvent,
    items: List<Material>,
): Set<ProductionAction> =
    when {
        type == Material.CHISELED_BOOKSHELF -> bookshelfInput(event, items)
        type.name.endsWith("_SHELF") -> shelfInput(event)
        items.isNotEmpty() -> items.mapNotNull(::activationWith).toSet()
        activatesWithoutSpecialItem() -> setOf(ProductionAction.ITEM)
        else -> emptySet()
    }

private fun Block.activationWith(item: Material): ProductionAction? =
    when {
        type == Material.LECTERN -> ProductionAction.ITEM.takeIf { acceptsBook(item) }
        item == Material.LEAD && Tag.FENCES.isTagged(type) -> ProductionAction.INTERACT
        Tag.ALL_SIGNS.isTagged(type) && item.isSignApplicator() -> ProductionAction.ITEM
        type == Material.SWEET_BERRY_BUSH && item == Material.BONE_MEAL -> ripeHarvest()
        type == Material.COPPER_GOLEM_STATUE && Tag.ITEMS_AXES.isTagged(item) -> ProductionAction.SPAWN
        type == Material.DECORATED_POT -> directAction(type, item)
        activatesWithoutSpecialItem() -> ProductionAction.ITEM
        else -> directAction(type, item)
    }

private fun Block.acceptsBook(item: Material): Boolean {
    val empty = !(blockData as Lectern).hasBook()
    return empty && Tag.ITEMS_LECTERN_BOOKS.isTagged(item)
}

private fun Material.isSignApplicator(): Boolean =
    when (this) {
        Material.HONEYCOMB, Material.INK_SAC, Material.GLOW_INK_SAC -> true
        else -> Tag.ITEMS_DYES.isTagged(this)
    }

private fun Block.ripeHarvest(): ProductionAction? {
    val bush = blockData as Ageable
    return ProductionAction.ITEM.takeIf { bush.age == bush.maximumAge }
}

internal fun directAction(
    block: Material,
    item: Material,
): ProductionAction? =
    when {
        block in cauldrons && itemAction(item) == ProductionAction.BUCKET -> ProductionAction.BUCKET
        block == Material.DECORATED_POT -> ProductionAction.ITEM
        block in shearTargets && item == Material.SHEARS -> ProductionAction.SHEAR
        block in spawners && item.name.endsWith("_SPAWN_EGG") -> ProductionAction.SPAWN
        block in directInputs && itemAction(item) == ProductionAction.ITEM -> ProductionAction.ITEM
        else -> null
    }

private val cauldrons =
    setOf(
        Material.CAULDRON,
        Material.WATER_CAULDRON,
        Material.LAVA_CAULDRON,
        Material.POWDER_SNOW_CAULDRON,
    )

private val shearTargets = setOf(Material.BEEHIVE, Material.BEE_NEST, Material.PUMPKIN)
private val spawners = setOf(Material.SPAWNER, Material.TRIAL_SPAWNER)

// A reviewed block can go into a pot or shelf. Other targets can release an item even with an empty hand.
private fun Block.activatesWithoutSpecialItem(): Boolean =
    when (type) {
        Material.DECORATED_POT, Material.CAKE -> true
        Material.JUKEBOX -> (blockData as Jukebox).hasRecord()
        Material.RESPAWN_ANCHOR -> (blockData as RespawnAnchor).charges > 0 && !world.isRespawnAnchorWorks
        Material.COMPOSTER -> (blockData as Levelled).let { it.level == it.maximumLevel }
        Material.SWEET_BERRY_BUSH -> (blockData as Ageable).age >= RIPE_AGE
        Material.CAVE_VINES, Material.CAVE_VINES_PLANT -> (blockData as CaveVinesPlant).hasBerries()
        else -> hasDirectInputVariant()
    }

private const val RIPE_AGE = 2

private fun Block.hasDirectInputVariant(): Boolean =
    when {
        Tag.BEDS.isTagged(type) -> !world.isBedWorks
        type.name.startsWith("POTTED_") -> true
        type.name.endsWith("CANDLE_CAKE") -> true
        type.name.endsWith("COPPER_GOLEM_STATUE") -> true
        else -> false
    }

private val directInputs =
    setOf(
        Material.DECORATED_POT,
        Material.JUKEBOX,
        Material.TNT,
        Material.PUMPKIN,
        Material.SUSPICIOUS_GRAVEL,
        Material.SUSPICIOUS_SAND,
        Material.CAKE,
        Material.FLOWER_POT,
        Material.CAMPFIRE,
        Material.SOUL_CAMPFIRE,
        Material.COMPOSTER,
        Material.CAULDRON,
        Material.WATER_CAULDRON,
        Material.LAVA_CAULDRON,
        Material.POWDER_SNOW_CAULDRON,
        Material.BEEHIVE,
        Material.BEE_NEST,
        Material.VAULT,
        Material.SPAWNER,
        Material.TRIAL_SPAWNER,
        Material.RESPAWN_ANCHOR,
        Material.END_PORTAL_FRAME,
        Material.SWEET_BERRY_BUSH,
        Material.CAVE_VINES,
        Material.CAVE_VINES_PLANT,
    )
