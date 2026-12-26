// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.transfer

import org.bukkit.entity.ChestedHorse
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCreativeEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.PlayerInventory
import org.bukkit.inventory.SaddledMountInventory
import ru.h1karo.sharecontrol.core.restrictions.transfer.Endpoint
import ru.h1karo.sharecontrol.core.restrictions.transfer.Operation
import ru.h1karo.sharecontrol.core.restrictions.transfer.Transfer

internal fun InventoryView.otherPlayer(): Player? {
    val top = topInventory as? PlayerInventory ?: return null
    return (top.holder as? Player)?.takeUnless { it === player }
}

internal fun InventoryView.endpoint(): Endpoint {
    val top = topInventory
    return when {
        top is PlayerInventory -> otherPlayer()?.let { Endpoint.PLAYER } ?: Endpoint.UNKNOWN
        top is SaddledMountInventory && (top.holder as? ChestedHorse)?.isCarryingChest == true -> Endpoint.UNKNOWN
        top is SaddledMountInventory -> Endpoint.EQUIPMENT
        top.type == InventoryType.MERCHANT -> Endpoint.MERCHANT
        top.type in storage -> Endpoint.CONTAINER
        top.type in personal -> Endpoint.PERSONAL
        else -> Endpoint.UNKNOWN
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

private val pickups =
    setOf(
        InventoryAction.PICKUP_ALL,
        InventoryAction.PICKUP_HALF,
        InventoryAction.PICKUP_ONE,
        InventoryAction.PICKUP_SOME,
        InventoryAction.PICKUP_FROM_BUNDLE,
        InventoryAction.PICKUP_ALL_INTO_BUNDLE,
        InventoryAction.PICKUP_SOME_INTO_BUNDLE,
        InventoryAction.COLLECT_TO_CURSOR,
        InventoryAction.CLONE_STACK,
    )

internal fun InventoryClickEvent.transfer(): Transfer {
    // Reauthorize the entire view even for bottom clicks. Shift and collection can touch both sides.
    val menu = view.endpoint()
    val unknown = action == InventoryAction.UNKNOWN || click == ClickType.UNKNOWN
    val dropping = action in drops || click == ClickType.DROP || click == ClickType.CONTROL_DROP
    return when {
        unknown -> Transfer(Endpoint.PERSONAL, menu, Operation.UNKNOWN)
        dropping -> Transfer(menu, Endpoint.GROUND, Operation.DROP)
        this is InventoryCreativeEvent && rawSlot < 0 -> Transfer(menu, Endpoint.GROUND, Operation.DROP)
        action in pickups -> Transfer(menu, Endpoint.PERSONAL, Operation.CLICK)
        else -> Transfer(Endpoint.PERSONAL, menu, Operation.CLICK)
    }
}
