// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.changes

import com.destroystokyo.paper.event.server.ServerTickEndEvent
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockChanges
import ru.h1karo.sharecontrol.paper.blocks.placement.items.PlacementItemUses

internal class BlockChangeListener(
    private val itemUses: PlacementItemUses,
    private val pending: PendingBlockChanges,
) : Listener {
    @EventHandler
    @Suppress("UNUSED_PARAMETER")
    fun onTickEnd(event: ServerTickEndEvent) {
        itemUses.finishTick()
        pending.settle()
    }
}
