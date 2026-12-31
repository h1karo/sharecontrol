// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing

import com.destroystokyo.paper.event.server.ServerTickEndEvent
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent

internal class BedRefundListener(
    private val queue: BedRefundQueue,
) : Listener {
    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) = queue.recover(event.player)

    @EventHandler
    fun onTickEnd(event: ServerTickEndEvent) {
        if (event.tickNumber % RETRY_INTERVAL == 0) {
            queue.retry()
        }
    }

    private companion object {
        const val RETRY_INTERVAL = 20
    }
}
