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
    private val inputs =
        if (crafting == null) {
            top.temporaryInputSlots().mapNotNull { slot ->
                top.getItem(slot).present()?.let { slot to it }
            }
        } else {
            emptyList()
        }
    private val cursor = view.cursor.present()
    val items: List<ItemStack> =
        listOfNotNull(cursor) + matrix.orEmpty().mapNotNull { it.present() } + inputs.map { it.second }

    @Suppress("TooGenericExceptionCaught")
    fun clearAnd(store: () -> Unit) {
        try {
            clear()
            store()
        } catch (failure: RuntimeException) {
            runCatching { restore() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    private fun clear() {
        if (cursor != null) {
            view.setCursor(null)
        }

        if (crafting != null && matrix != null && matrix.any { it.present() != null }) {
            crafting.setMatrix(arrayOfNulls(matrix.size))
        }

        for ((slot, _) in inputs) {
            top.setItem(slot, null)
        }
    }

    private fun restore() {
        if (cursor != null) {
            view.setCursor(cursor)
        }

        if (crafting != null && matrix != null && matrix.any { it.present() != null }) {
            crafting.setMatrix(matrix)
        }

        for ((slot, item) in inputs) {
            top.setItem(slot, item)
        }
    }

    private fun ItemStack?.present(): ItemStack? = this?.takeUnless(ItemStack::isEmpty)
}

internal fun Inventory.hasTemporaryProfileSlots(): Boolean =
    this is CraftingInventory || !temporaryInputSlots().isEmpty()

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
