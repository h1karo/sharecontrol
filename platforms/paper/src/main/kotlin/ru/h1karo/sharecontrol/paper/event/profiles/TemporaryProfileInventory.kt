// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import org.bukkit.inventory.AnvilInventory
import org.bukkit.inventory.BeaconInventory
import org.bukkit.inventory.CartographyInventory
import org.bukkit.inventory.CraftingInventory
import org.bukkit.inventory.EnchantingInventory
import org.bukkit.inventory.GrindstoneInventory
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.LoomInventory
import org.bukkit.inventory.MerchantInventory
import org.bukkit.inventory.SmithingInventory
import org.bukkit.inventory.StonecutterInventory

internal class TemporaryProfileInventory(
    private val view: InventoryView,
) {
    private val top = view.topInventory
    private val crafting = top as? CraftingInventory
    private val matrix = crafting?.matrix
    private val inputSlots =
        if (crafting == null) {
            top.temporaryInputSlots().filter { top.getItem(it).present() != null }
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

internal fun Inventory.hasTemporaryProfileSlots(): Boolean = this is CraftingInventory || !temporaryInputSlots().isEmpty()

// Use native input inventories. A plugin-owned inventory can advertise the same InventoryType.
private fun Inventory.temporaryInputSlots(): IntRange =
    when (this) {
        is AnvilInventory,
        is CartographyInventory,
        is EnchantingInventory,
        is GrindstoneInventory,
        is MerchantInventory,
        -> 0..1
        is BeaconInventory, is StonecutterInventory -> 0..0
        is LoomInventory, is SmithingInventory -> 0..2
        else -> IntRange.EMPTY
    }
