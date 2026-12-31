// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production.items

import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.data.Directional
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.InventoryHolder
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionAction

internal fun Block.shelfInput(event: PlayerInteractEvent): Set<ProductionAction> {
    val front = (blockData as Directional).facing == event.blockFace
    return if (front && event.hand != EquipmentSlot.OFF_HAND) setOf(ProductionAction.ITEM) else emptySet()
}

internal fun Block.opensMenu(): Boolean = type in menus || getState(false) is InventoryHolder

private val menus =
    setOf(
        Material.LECTERN,
        Material.CRAFTER,
        Material.ENDER_CHEST,
        Material.CRAFTING_TABLE,
        Material.SMITHING_TABLE,
        Material.CARTOGRAPHY_TABLE,
        Material.ENCHANTING_TABLE,
        Material.ANVIL,
        Material.CHIPPED_ANVIL,
        Material.DAMAGED_ANVIL,
        Material.GRINDSTONE,
        Material.STONECUTTER,
        Material.LOOM,
    )
