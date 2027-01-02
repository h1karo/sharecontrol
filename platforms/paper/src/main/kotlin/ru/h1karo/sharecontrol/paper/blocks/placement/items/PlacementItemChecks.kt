// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.placement.items

import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory

internal interface PlacementItemChecks {
    fun interface Resolver {
        fun resolve(): PlacementItemChecks
    }

    fun isSameNativeStack(
        first: ItemStack,
        second: ItemStack,
    ): Boolean

    /** Read a consumed last item only while the original slot still holds its native stack. */
    fun findDepletedItem(
        inventory: PlayerInventory,
        mainHandSlot: Int?,
        context: ItemStack,
    ): ItemStack?

    fun isBlockItem(stack: ItemStack?): Boolean
}
