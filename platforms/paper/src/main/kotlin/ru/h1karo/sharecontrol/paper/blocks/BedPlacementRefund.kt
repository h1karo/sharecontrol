// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.block.BlockMultiPlaceEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import java.util.UUID

/** Observes Paper 26.3's synchronous item-use completion before a later inventory change. */
internal class BedPlacementRefund private constructor(
    private val player: Player,
    private val mainHandSlot: Int?,
    private val liveStack: ItemStack,
) {
    private val id = UUID.randomUUID()
    private val initial = liveStack.clone()
    private var expectsDebit = false
    private var consumed = false

    fun expectDebit() {
        expectsDebit = liveStack.amount == initial.amount && liveStack.isSimilar(initial)
    }

    fun observeItemUse() {
        consumed = expectsDebit && liveStack.amount == initial.amount - 1
    }

    fun enqueueIfConsumed(refunds: BedRefunds): Boolean {
        val item = initial.asOne()
        return !consumed || refunds.enqueue(id, player, mainHandSlot, item)
    }

    companion object {
        fun capture(event: BlockMultiPlaceEvent): BedPlacementRefund? {
            val stack = event.itemInHand
            if (stack.type != Material.WHITE_BED || stack.isEmpty) {
                return null
            }

            val player = event.player
            val slot = if (event.hand == EquipmentSlot.HAND) player.inventory.heldItemSlot else null
            return BedPlacementRefund(player, slot, stack)
        }
    }
}
