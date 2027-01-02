// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.placement.items

import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import java.lang.reflect.Field
import java.lang.reflect.Method

/** Distinct Bukkit mirrors can refer to the same native stack. */
internal class PaperPlacementItemChecks private constructor(
    private val unwrap: Method,
    private val item: Method,
    private val blockItem: Class<*>,
    private val count: Field,
    private val depleted: DepletedStack,
) : PlacementItemChecks {
    override fun isSameNativeStack(
        first: ItemStack,
        second: ItemStack,
    ): Boolean = unwrap.invoke(null, first) === unwrap.invoke(null, second)

    override fun findDepletedItem(
        inventory: PlayerInventory,
        mainHandSlot: Int?,
        context: ItemStack,
    ): ItemStack? {
        val native = unwrap.invoke(null, context)
        // getCount() clamps both 1 -> 0 and an already empty stack's 0 -> -1 to zero.
        return if (count.getInt(native) == 0) depleted.findItem(inventory, mainHandSlot, native) else null
    }

    // A Bukkit read of a depleted slot returns null or a mirror without a handle.
    private class DepletedStack(
        private val inventoryHandle: Method,
        private val slotItem: Method,
        private val offhand: Int,
        private val copy: Method,
        private val setCount: Method,
        private val mirror: Method,
    ) {
        fun findItem(
            inventory: PlayerInventory,
            mainHandSlot: Int?,
            context: Any,
        ): ItemStack? {
            val handle = inventoryHandle.invoke(inventory)
            if (slotItem.invoke(handle, mainHandSlot ?: offhand) !== context) {
                return null
            }

            // Paper's copy(true) preserves the type and components at zero. Never refill the live stack.
            val snapshot = copy.invoke(context, true)
            setCount.invoke(snapshot, 1)
            return mirror.invoke(null, snapshot) as ItemStack
        }
    }

    override fun isBlockItem(stack: ItemStack?): Boolean {
        if (stack == null || stack.isEmpty) {
            return false
        }

        return blockItem.isInstance(item.invoke(unwrap.invoke(null, stack)))
    }

    companion object : PlacementItemChecks.Resolver {
        /** Resolve the native API during ATTACH before registering any placement listener. */
        override fun resolve(): PaperPlacementItemChecks {
            val craftStack = Class.forName("org.bukkit.craftbukkit.inventory.CraftItemStack")
            val unwrap = craftStack.getMethod("unwrap", ItemStack::class.java)
            val item = unwrap.returnType.getMethod("getItem")
            val blockItem = Class.forName("net.minecraft.world.item.BlockItem")
            val stack = unwrap.returnType
            val count = stack.getDeclaredField("count")
            val readable = count.trySetAccessible()
            check(readable && count.type == Int::class.java) { "Cannot read native item count" }

            val craftInventory = Class.forName("org.bukkit.craftbukkit.inventory.CraftInventoryPlayer")
            val inventory = craftInventory.getMethod("getInventory")
            val depleted =
                DepletedStack(
                    inventory,
                    inventory.returnType.getMethod("getItem", Int::class.java),
                    inventory.returnType.getField("SLOT_OFFHAND").getInt(null),
                    stack.getMethod("copy", Boolean::class.java),
                    stack.getMethod("setCount", Int::class.java),
                    craftStack.getMethod("asBukkitMirror", stack),
                )
            return PaperPlacementItemChecks(unwrap, item, blockItem, count, depleted)
        }
    }
}
