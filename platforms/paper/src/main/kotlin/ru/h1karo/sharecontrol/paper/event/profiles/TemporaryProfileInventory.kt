// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import org.bukkit.event.inventory.InventoryType
import org.bukkit.inventory.CraftingInventory
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack

internal class TemporaryProfileInventory(
    private val view: InventoryView,
) {
    private val top = view.topInventory
    private val crafting = top as? CraftingInventory
    private val matrix = crafting?.matrix
    private val inputSlots =
        if (crafting == null) {
            top.type.temporaryInputSlots().filter { top.getItem(it).present() != null }
        } else {
            emptyList()
        }
    private val cursor = view.cursor.present()
    val items: List<ItemStack> =
        listOfNotNull(cursor) + matrix.orEmpty().mapNotNull { it.present() } +
            inputSlots.mapNotNull { top.getItem(it).present() }

    fun clear() {
        if (cursor != null) {
            view.setCursor(null)
        }

        if (crafting != null && matrix != null && matrix.any { it.present() != null }) {
            crafting.setMatrix(arrayOfNulls(matrix.size))
        }

        for (slot in inputSlots) {
            top.setItem(slot, null)
        }
    }

    private fun ItemStack?.present(): ItemStack? = this?.takeUnless(ItemStack::isEmpty)
}

internal fun InventoryType.hasTemporaryProfileSlots(): Boolean =
    this == InventoryType.CRAFTING || this == InventoryType.WORKBENCH || !temporaryInputSlots().isEmpty()

// These are per-view inputs. Results are derived by Paper, and shared storage belongs to its holder.
private fun InventoryType.temporaryInputSlots(): IntRange =
    when (this) {
        InventoryType.ANVIL,
        InventoryType.CARTOGRAPHY,
        InventoryType.ENCHANTING,
        InventoryType.GRINDSTONE,
        InventoryType.MERCHANT,
        -> 0..1
        InventoryType.BEACON, InventoryType.STONECUTTER -> 0..0
        InventoryType.LOOM, InventoryType.SMITHING -> 0..2
        else -> IntRange.EMPTY
    }
