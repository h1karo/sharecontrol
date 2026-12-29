// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.context

import org.bukkit.GameMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.context.PlayerMode

internal class PlayerModeTest {
    @Test
    fun mapsEveryPaperModeToTheMatchingPlayerMode() {
        assertEquals(PlayerMode.SURVIVAL, GameMode.SURVIVAL.playerMode())
        assertEquals(PlayerMode.CREATIVE, GameMode.CREATIVE.playerMode())
        assertEquals(PlayerMode.ADVENTURE, GameMode.ADVENTURE.playerMode())
        assertEquals(PlayerMode.SPECTATOR, GameMode.SPECTATOR.playerMode())
    }
}
