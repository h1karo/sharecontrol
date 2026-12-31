// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds

import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent

internal class BedUseGuard(
    private val beds: BedOriginReader,
) : Listener {
    @EventHandler(priority = EventPriority.MONITOR)
    fun guardBedUse(event: PlayerInteractEvent) {
        val block = event.clickedBlock ?: return
        val usesDebugStick = event.material == Material.DEBUG_STICK
        val selectsWithDebugStick = usesDebugStick && event.action == Action.LEFT_CLICK_BLOCK
        val affectsBed = event.action == Action.RIGHT_CLICK_BLOCK || selectsWithDebugStick
        if (affectsBed && block.type == Material.WHITE_BED) {
            preventMarkedBedUse(event, block, usesDebugStick)
        }
    }

    private fun preventMarkedBedUse(
        event: PlayerInteractEvent,
        block: Block,
        usesDebugStick: Boolean,
    ) {
        val blockUse = event.useInteractedBlock()
        val skipsBlockUse = usesHeldItemWhileSneaking(event.player)
        if (!usesDebugStick && (blockUse == Event.Result.DENY || skipsBlockUse)) {
            return
        }

        // Unsafe bed use removes both parts before dispatching an explosion event.
        // Paper skips the bed on secondary use with either hand occupied, even when block use is ALLOW.
        val access = beds.evaluateUnmarkedAccess(block)
        if (access == BedOriginReader.Access.DENIED) {
            event.setUseInteractedBlock(Event.Result.DENY)

            if (usesDebugStick) {
                event.setUseItemInHand(Event.Result.DENY)
            }
        }
    }

    private fun usesHeldItemWhileSneaking(player: Player): Boolean {
        if (!player.isSneaking) {
            return false
        }

        val inventory = player.inventory
        return !inventory.itemInMainHand.isEmpty || !inventory.itemInOffHand.isEmpty
    }
}
