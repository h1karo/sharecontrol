// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import java.util.UUID

/** Paper 26.3 applies the staged debit only if dispatch left the original stack unchanged. */
internal class BedPlacementRefund private constructor(
    private val playerId: UUID,
    private val mainHandSlot: Int?,
    private val liveStack: ItemStack,
) {
    private val id = UUID.randomUUID()
    private val initial = liveStack.clone()
    private var consumed = false

    fun expectsDebit(): Boolean = liveStack == initial

    fun observeItemUse() {
        // Physics can already have restocked the hand by the time Paper awards USE_ITEM.
        consumed = true
    }

    fun enqueueIfConsumed(refunds: BedRefunds): Boolean {
        val item = initial.asOne()
        return !consumed || refunds.enqueue(id, playerId, mainHandSlot, item)
    }

    companion object {
        fun capture(event: BlockMultiPlaceEvent): BedPlacementRefund? {
            val stack = event.itemInHand
            if (stack.type != Material.WHITE_BED || stack.isEmpty || event.player.gameMode == GameMode.CREATIVE) {
                return null
            }

            val player = event.player
            val slot = if (event.hand == EquipmentSlot.HAND) player.inventory.heldItemSlot else null
            return BedPlacementRefund(player.uniqueId, slot, stack)
        }
    }
}
