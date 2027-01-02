// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.temporary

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
import org.bukkit.inventory.PlayerInventory
import org.bukkit.inventory.SmithingInventory
import org.bukkit.inventory.StonecutterInventory

internal class TemporaryProfileInventory private constructor(
    private val view: InventoryView,
    private val top: Inventory,
    private val inputs: List<Input>,
) {
    private var nextInput = 0
    private var clearFailure: RuntimeException? = null
    val items: List<ItemStack> = inputs.map(Input::item)

    // Count each stack independently. If a merge is necessary, let the profile queue do it safely.
    fun overflows(inventory: PlayerInventory): Boolean {
        val slots =
            items.sumOf { item ->
                val limit = minOf(inventory.maxStackSize, item.maxStackSize)
                1 + (item.amount - 1) / limit
            }
        val space = inventory.storageContents.count { it == null || it.isEmpty }
        return slots > space
    }

    // A preparation callback can populate a slot that was empty in the original snapshot.
    fun hasLiveInputs(): Boolean {
        if (view.cursor.present() != null) {
            return true
        }

        return top.temporaryInputSlots().any { read(it).present() != null }
    }

    @Suppress("TooGenericExceptionCaught")
    fun <T> clearAnd(
        canRestore: () -> Boolean = { true },
        preserve: (List<ItemStack>) -> Unit = {},
        store: () -> T,
    ): T {
        try {
            clearRemaining()
            clearFailure?.let { throw it }
            check(inputs.all { read(it.slot).present() == null }) { "A temporary slot was refilled during retention" }
            return store()
        } catch (failure: RuntimeException) {
            clearFailure = failure
            throw recover(canRestore, preserve, failure)
        }
    }

    /** Nested closes share the drain. Only clearAnd can recover and propagate its failure. */
    @Suppress("TooGenericExceptionCaught")
    fun clearRemaining() {
        try {
            while (nextInput < inputs.size && clearFailure == null) {
                val (slot, item) = inputs[nextInput]
                val current = read(slot)
                check(current === item || current == item) { "A temporary input changed during retention" }
                // Removing a crafting input can synchronously close this view again.
                nextInput++
                set(slot, null)
            }
        } catch (failure: RuntimeException) {
            val primary = clearFailure
            clearFailure =
                if (primary == null || primary === failure) {
                    failure
                } else {
                    IllegalStateException("Temporary input clearing failed", primary).apply { addSuppressed(failure) }
                }
        }
    }

    private fun recover(
        canRestore: () -> Boolean,
        preserve: (List<ItemStack>) -> Unit,
        failure: RuntimeException,
    ): RuntimeException {
        val secondary = mutableListOf<Throwable>()
        val uncertain = mutableListOf<ItemStack>()
        for ((slot, item) in inputs.take(nextInput)) {
            // Each write can close the view or let another listener refill a later slot.
            val restored = runCatching { canRestore() && restoreIfEmpty(slot, item) }
            restored.onFailure { secondary += it }
            if (!restored.getOrDefault(false)) {
                uncertain += item
            }
        }

        if (uncertain.isNotEmpty()) {
            runCatching { preserve(uncertain) }.onFailure { secondary += it }
        }

        if (secondary.isEmpty()) {
            return failure
        }

        // The store may throw the same exception for both writes or reuse it on a later attempt.
        val incident = IllegalStateException("Temporary input recovery failed", failure)
        secondary.forEach(incident::addSuppressed)
        return incident
    }

    private fun restoreIfEmpty(
        slot: Int?,
        item: ItemStack,
    ): Boolean {
        val current = read(slot)
        if (current.present() != null) {
            return false
        }

        set(slot, item.clone())
        val restored = read(slot)
        return restored === item || restored == item
    }

    private fun read(slot: Int?): ItemStack? = if (slot == null) view.cursor else top.getItem(slot)

    private fun set(
        slot: Int?,
        item: ItemStack?,
    ) {
        if (slot == null) {
            view.setCursor(item)
        } else {
            top.setItem(slot, item)
        }
    }

    private data class Input(
        val slot: Int?,
        val item: ItemStack,
    )

    companion object {
        fun capture(view: InventoryView): TemporaryProfileInventory {
            val top = view.topInventory
            val inputs =
                buildList {
                    view.cursor.present()?.let { add(Input(null, it.clone())) }

                    for (slot in top.temporaryInputSlots()) {
                        top.getItem(slot).present()?.let { add(Input(slot, it.clone())) }
                    }
                }
            return TemporaryProfileInventory(view, top, inputs)
        }

        private fun ItemStack?.present(): ItemStack? = this?.takeUnless(ItemStack::isEmpty)
    }
}

internal fun Inventory.hasTemporaryProfileSlots() = this is CraftingInventory || !temporaryInputSlots().isEmpty()

// Use native input inventories. A plugin-owned inventory can advertise the same InventoryType.
private fun Inventory.temporaryInputSlots(): IntRange =
    when (this) {
        // In the native crafting inventory, index zero is the result.
        is CraftingInventory -> 1..matrix.size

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
