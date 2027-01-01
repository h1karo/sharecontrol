// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.transfer

import org.bukkit.entity.Horse
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCreativeEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.PlayerInventory
import org.bukkit.inventory.SaddledMountInventory
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer.Operation
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer.Scope

internal fun InventoryView.otherPlayer(): Player? {
    val top = topInventory as? PlayerInventory ?: return null
    return (top.holder as? Player)?.takeUnless { it === player }
}

internal fun InventoryView.authorizationScope(): Scope {
    val top = topInventory
    return when {
        top is PlayerInventory -> otherPlayer()?.let { Scope.PLAYER } ?: Scope.UNKNOWN
        top is SaddledMountInventory && top.holder is Horse -> Scope.EQUIPMENT
        top is SaddledMountInventory -> Scope.UNKNOWN
        top.type == InventoryType.MERCHANT -> Scope.MERCHANT
        top.type in storage -> Scope.CONTAINER
        top.type in personal -> Scope.PERSONAL
        else -> Scope.UNKNOWN
    }
}

private val storage =
    setOf(
        InventoryType.CHEST,
        InventoryType.ENDER_CHEST,
        InventoryType.BARREL,
        InventoryType.SHULKER_BOX,
        InventoryType.HOPPER,
        InventoryType.DISPENSER,
        InventoryType.DROPPER,
        InventoryType.CRAFTER,
        InventoryType.FURNACE,
        InventoryType.BLAST_FURNACE,
        InventoryType.SMOKER,
        InventoryType.BREWING,
        InventoryType.LECTERN,
        InventoryType.BEACON,
    )

private val personal =
    setOf(
        InventoryType.CRAFTING,
        InventoryType.WORKBENCH,
        InventoryType.ENCHANTING,
        InventoryType.ANVIL,
        InventoryType.SMITHING,
        InventoryType.LOOM,
        InventoryType.CARTOGRAPHY,
        InventoryType.GRINDSTONE,
        InventoryType.STONECUTTER,
    )

private val drops =
    setOf(
        InventoryAction.DROP_ALL_CURSOR,
        InventoryAction.DROP_ONE_CURSOR,
        InventoryAction.DROP_ALL_SLOT,
        InventoryAction.DROP_ONE_SLOT,
    )

internal fun InventoryClickEvent.authorization(): Transfer {
    // Reauthorize the entire view even for bottom clicks. Shift and collection can touch both sides.
    val menu = view.authorizationScope()
    val unknown = action == InventoryAction.UNKNOWN || click == ClickType.UNKNOWN
    val dropping = action in drops || click == ClickType.DROP || click == ClickType.CONTROL_DROP
    return when {
        unknown -> Transfer(menu, Operation.UNKNOWN)
        dropping -> Transfer(menu, Operation.DROP)
        this is InventoryCreativeEvent && rawSlot < 0 -> Transfer(menu, Operation.DROP)
        else -> Transfer(menu, Operation.CLICK)
    }
}
