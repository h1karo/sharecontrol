// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.placement.items

import org.bukkit.inventory.ItemStack
import java.lang.reflect.Method

/** Distinct Bukkit mirrors can refer to the same native stack. */
internal class PaperPlacementItemChecks private constructor(
    private val unwrap: Method,
    private val item: Method,
    private val blockItem: Class<*>,
) : PlacementItemChecks {
    override fun isSameNativeStack(
        first: ItemStack,
        second: ItemStack,
    ): Boolean = unwrap.invoke(null, first) === unwrap.invoke(null, second)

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
            return PaperPlacementItemChecks(unwrap, item, blockItem)
        }
    }
}
