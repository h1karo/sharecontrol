// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission.visits

import org.bukkit.GameMode
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.junit.jupiter.api.Assertions.assertEquals

internal class VisitRequests(
    private val veto: Veto,
) : Listener {
    var survival = 0

    @EventHandler(priority = EventPriority.LOWEST)
    fun observe(event: PlayerGameModeChangeEvent) {
        assertEquals(PlayerGameModeChangeEvent.Cause.PLUGIN, event.cause)

        if (event.newGameMode == GameMode.SURVIVAL) {
            survival++
            if (survival == 1 && veto == Veto.EARLY) {
                event.isCancelled = true
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun vetoPrepared(event: PlayerGameModeChangeEvent) {
        if (event.newGameMode == GameMode.ADVENTURE || (survival == 1 && veto == Veto.PREPARED)) {
            event.isCancelled = true
        }
    }

    enum class Veto { EARLY, PREPARED, NONE }
}
