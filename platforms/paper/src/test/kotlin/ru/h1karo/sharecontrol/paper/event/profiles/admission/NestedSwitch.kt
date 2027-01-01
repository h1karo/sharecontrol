// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import org.bukkit.GameMode
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerGameModeChangeEvent

internal class NestedSwitch(
    private val nested: GameMode,
    private val vetoNested: Boolean = true,
    private val vetoFallback: Boolean = false,
) : Listener {
    val requests = mutableListOf<GameMode>()

    @EventHandler(priority = EventPriority.HIGH)
    fun nest(event: PlayerGameModeChangeEvent) {
        requests += event.newGameMode
        if (requests.size == 1) {
            event.isCancelled = true
            event.player.gameMode = nested
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun veto(event: PlayerGameModeChangeEvent) {
        when (requests.size) {
            2 -> event.isCancelled = vetoNested
            3 -> event.isCancelled = vetoFallback
        }
    }
}
