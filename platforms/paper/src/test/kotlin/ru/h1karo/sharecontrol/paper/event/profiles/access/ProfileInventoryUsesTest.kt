// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.access

import com.destroystokyo.paper.event.server.ServerTickEndEvent
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.paper.testing.proxy
import java.util.UUID

internal class ProfileInventoryUsesTest {
    @Test
    fun reservationsAndConflictsEndAtTickOrShutdownAndStayWithTheOriginalSession() {
        val uses = ProfileInventoryUses()
        val original = session(UUID.randomUUID())
        val replacement = session(original.uniqueId)
        assertEquals(original.uniqueId, replacement.uniqueId)
        uses.reservePlacementUntilTickEnd(original)
        assertTrue(original in uses)
        assertFalse(uses.placementConflicted(original))
        assertFalse(uses.recordSwitchConflictIfReserved(replacement))
        assertTrue(uses.recordSwitchConflictIfReserved(original))
        assertTrue(uses.placementConflicted(original))
        uses.reserveUntilTickEnd(original)
        assertTrue(uses.placementConflicted(original))
        uses.reservePlacementUntilTickEnd(original)
        assertFalse(uses.placementConflicted(original))
        assertTrue(uses.recordSwitchConflictIfReserved(original))

        uses.onTickEnd(ServerTickEndEvent(1, 0.0, 0))
        assertFalse(original in uses)
        assertFalse(uses.placementConflicted(original))

        uses.reserveUntilTickEnd(replacement)
        assertTrue(uses.recordSwitchConflictIfReserved(replacement))
        assertTrue(uses.placementConflicted(replacement))
        uses.clear()
        assertFalse(replacement in uses)
        assertFalse(uses.placementConflicted(replacement))
    }

    private fun session(id: UUID): Player =
        proxy(Player::class.java) {
            check(it == "getUniqueId") { "Unexpected player call: $it" }
            id
        }
}
