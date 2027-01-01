// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production.entities

import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.entity.Bucketable
import io.papermc.paper.entity.Leashable
import io.papermc.paper.entity.Shearable
import org.bukkit.Material
import org.bukkit.entity.AbstractCow
import org.bukkit.entity.AbstractVillager
import org.bukkit.entity.Animals
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.CamelHusk
import org.bukkit.entity.Entity
import org.bukkit.entity.Goat
import org.bukkit.entity.HappyGhast
import org.bukkit.entity.ItemFrame
import org.bukkit.entity.Mannequin
import org.bukkit.entity.Minecart
import org.bukkit.entity.Mob
import org.bukkit.entity.Player
import org.bukkit.entity.Vehicle
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.SpawnEggMeta
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionAction
import ru.h1karo.sharecontrol.paper.event.restrictions.production.isSpawnEgg

// A null decision defers to the menu, mount or leash event that identifies the actual operation.
internal fun Entity.contactAction(
    player: Player,
    item: ItemStack,
): ProductionAction? =
    when {
        this is ItemFrame -> ProductionAction.FRAME
        this is ArmorStand || this is Mannequin -> ProductionAction.EQUIPMENT
        this is Minecart && this is InventoryHolder -> null
        this is Mob && item.spawns(this) -> ProductionAction.SPAWN
        this is Mob && item.type == Material.NAME_TAG && item.itemMeta.hasCustomName() -> ProductionAction.INTERACT
        else -> ordinaryContact(player, item.type)
    }

private fun Entity.ordinaryContact(
    player: Player,
    item: Material,
): ProductionAction? =
    when {
        item == Material.SHEARS && canShear(player) -> ProductionAction.SHEAR
        changesLead(player, item) -> ProductionAction.INTERACT
        offersMenu(player.isSneaking) -> null
        this is Vehicle && item == Material.SHEARS -> null
        acceptsFood(player, item) -> ProductionAction.FEED
        acceptsBucket(item) -> ProductionAction.BUCKET
        else -> ProductionAction.INTERACT
    }

private fun ItemStack.spawns(target: Mob): Boolean {
    if (!type.isSpawnEgg()) {
        return false
    }

    val custom = (itemMeta as? SpawnEggMeta)?.customSpawnedType
    return custom?.let { it == target.type } ?: (type.name == "${target.type.name}_SPAWN_EGG")
}

private fun Entity.changesLead(
    player: Player,
    item: Material,
): Boolean {
    if (this !is Leashable) {
        return false
    }

    val holder = if (isLeashed) leashHolder else null
    return when {
        holder == player -> true
        this is AbstractVillager || this is CamelHusk -> false
        else -> item == Material.LEAD && holder !is Player
    }
}

private fun Entity.canShear(player: Player): Boolean =
    when {
        this is Leashable && isLeashed -> true
        this is Shearable && readyToBeSheared() -> true
        this !is Mob || this is AbstractVillager -> false
        player.isSneaking || passengers.isNotEmpty() -> false
        else -> EquipmentSlot.entries.any { equipment.getItem(it).shearableEquipment() }
    }

private fun ItemStack.shearableEquipment(): Boolean = getData(DataComponentTypes.EQUIPPABLE)?.canBeSheared() == true

private fun Entity.acceptsFood(
    player: Player,
    item: Material,
): Boolean {
    if (this is HappyGhast && !player.isSneaking && canRide()) {
        return false
    }

    return this is Animals && isBreedItem(item)
}

private fun HappyGhast.canRide(): Boolean = isAdult && !equipment.getItem(EquipmentSlot.BODY).isEmpty

private fun Entity.acceptsBucket(item: Material): Boolean =
    when (item) {
        Material.BUCKET -> this is AbstractCow || this is Goat
        Material.WATER_BUCKET -> this is Bucketable
        else -> false
    }
