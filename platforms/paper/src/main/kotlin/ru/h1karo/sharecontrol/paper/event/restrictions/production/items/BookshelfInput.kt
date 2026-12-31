// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production.items

import org.bukkit.Material
import org.bukkit.Tag
import org.bukkit.block.Block
import org.bukkit.block.ChiseledBookshelf
import org.bukkit.event.player.PlayerInteractEvent
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionAction
import org.bukkit.block.data.type.ChiseledBookshelf as BookshelfData

internal fun Block.bookshelfInput(
    event: PlayerInteractEvent,
    items: List<Material>,
): Set<ProductionAction> {
    val data = blockData as BookshelfData
    if (event.blockFace != data.facing) {
        return emptySet()
    }

    // Paper 273 supplies a nullable, block-relative vector that getSlot accepts directly.
    // Recheck slot boundaries and missing hits before switching to world coordinates on a Paper upgrade.
    val hit = event.clickedPosition
    val slots = data.occupiedSlots
    val occupied = if (hit == null) slots.isNotEmpty() else (getState(false) as ChiseledBookshelf).getSlot(hit) in slots
    val insertion = items.any(Tag.ITEMS_BOOKSHELF_BOOKS::isTagged)
    return if (insertion || occupied) setOf(ProductionAction.ITEM) else emptySet()
}
