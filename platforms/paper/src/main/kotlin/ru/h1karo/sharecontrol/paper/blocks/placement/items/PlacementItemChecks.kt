// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.placement.items

import org.bukkit.inventory.ItemStack

internal interface PlacementItemChecks {
    fun interface Resolver {
        fun resolve(): PlacementItemChecks
    }

    fun isSameNativeStack(
        first: ItemStack,
        second: ItemStack,
    ): Boolean

    fun isBlockItem(stack: ItemStack?): Boolean
}
