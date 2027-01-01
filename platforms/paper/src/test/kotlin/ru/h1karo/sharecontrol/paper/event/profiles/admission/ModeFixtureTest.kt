// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import org.bukkit.GameMode
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class ModeFixtureTest {
    @Test
    fun failedScenarioReleasesModeHandlers() {
        val handlers = PlayerGameModeChangeEvent.getHandlerList()
        val before = handlers.registeredListeners.toList()
        val interruption = IllegalStateException("Interrupted scenario")
        val failure =
            assertThrows(IllegalStateException::class.java) {
                ModeFixture(GameMode.SURVIVAL).runCase {
                    assertTrue(handlers.registeredListeners.size > before.size)
                    throw interruption
                }
            }

        assertSame(interruption, failure)
        assertEquals(before, handlers.registeredListeners.toList())
    }
}
