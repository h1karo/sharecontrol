// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission.visits

import org.bukkit.GameMode
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModeFixture
import ru.h1karo.sharecontrol.paper.event.profiles.admission.die
import ru.h1karo.sharecontrol.paper.event.profiles.admission.respawn
import ru.h1karo.sharecontrol.paper.event.profiles.admission.visits.VisitRequests.Veto

internal class RespawnSettlementTest {
    @Test
    fun respawnSettlesAdventureBeforeItsTickAndKeepsTheEarlyVeto() = settleAdventure(tickFirst = false)

    @Test
    fun tickWhileDeadLeavesTheAdventureCheckToRespawn() = settleAdventure(tickFirst = true)

    private fun settleAdventure(tickFirst: Boolean) {
        ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL).runCase { fixture ->
            fixture.registerDeathListener()
            val order = VisitRequests(Veto.EARLY)
            fixture.events.register(order)
            fixture.actor.activeItem = true
            fixture.actor.onUseFinished = {
                fixture.player.gameMode = GameMode.ADVENTURE
                fixture.actor.enterRestrictedWorld()
            }
            fixture.actor.enterRestrictedWorld()
            assertPrepared(fixture, PlayerMode.ADVENTURE)
            assertEquals(0, order.survival)
            fixture.die()
            if (tickFirst) {
                fixture.runNextTick()
                assertPrepared(fixture, PlayerMode.ADVENTURE)
            }

            fixture.respawn()
            assertEquals(1, order.survival)
            assertNull(fixture.records.saved?.transition)

            if (!tickFirst) {
                fixture.runNextTick()
                assertEquals(1, order.survival)
                assertEquals(listOf(GameMode.CREATIVE), fixture.recoveries)
            }

            assertEquals(1, order.survival)
            assertCreative(fixture)
            fixture.die()
            fixture.respawn()
            assertEquals(2, order.survival)
            fixture.runNextTick()
            assertSurvival(fixture)
        }
    }

    @Test
    fun respawnDuringCleanupOwnsTheVetoBeforeTheOriginalCheckReturns() = respawnDuringCleanup(reserved = false)

    @Test
    fun respawnDuringDeferredCleanupOwnsTheVetoBeforeTheRetryReturns() = respawnDuringCleanup(reserved = true)

    private fun respawnDuringCleanup(reserved: Boolean) {
        ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL).runCase { fixture ->
            fixture.registerDeathListener()
            val order = VisitRequests(Veto.EARLY)
            fixture.events.register(order)
            fixture.actor.activeItem = true
            fixture.actor.onUseFinished = {
                fixture.player.gameMode = GameMode.ADVENTURE
                assertPrepared(fixture, PlayerMode.ADVENTURE)
                fixture.die()
                fixture.respawn()
                assertEquals(1, order.survival)
            }
            if (reserved) {
                fixture.inventoryUses.reserveUntilTickEnd(fixture.player)
            }

            fixture.actor.enterRestrictedWorld()
            if (reserved) {
                assertEquals(0, order.survival)
                fixture.inventoryUses.clear()
                fixture.runNextTick()
            }

            assertEquals(1, order.survival)
            fixture.runNextTick()
            assertEquals(1, order.survival)
            assertCreative(fixture)
            fixture.die()
            fixture.respawn()
            assertEquals(2, order.survival)
            fixture.runNextTick()
            assertSurvival(fixture)
        }
    }

    @Test
    fun respawnCanConsumeTheCheckBeforeTheReservedRetryRuns() {
        ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL).runCase { fixture ->
            fixture.registerDeathListener()
            val order = VisitRequests(Veto.EARLY)
            fixture.events.register(order)
            fixture.inventoryUses.reserveUntilTickEnd(fixture.player)
            fixture.actor.enterRestrictedWorld()
            fixture.inventoryUses.clear()
            fixture.die()
            fixture.respawn()
            assertEquals(1, order.survival)
            fixture.runNextTick()
            assertEquals(1, order.survival)
            assertEquals(listOf(GameMode.CREATIVE), fixture.recoveries)
            assertCreative(fixture)
        }
    }

    @Test
    fun respawnClaimsAnArrivalBeforeItsWorldListenerRuns() {
        val fixture = ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL)
        val order = VisitRequests(Veto.EARLY)
        fixture.events.register(
            object : Listener {
                @EventHandler(priority = EventPriority.LOWEST)
                fun beforeArrival(event: PlayerChangedWorldEvent) {
                    assertEquals("restricted", event.player.world.name)
                    fixture.die()
                    fixture.respawn()
                    assertEquals(1, order.survival)
                }
            },
        )
        fixture.runCase {
            fixture.registerDeathListener()
            fixture.events.register(order)
            fixture.player.gameMode = GameMode.ADVENTURE
            assertPrepared(fixture, PlayerMode.ADVENTURE)
            val restricted = fixture.actor.createWorld("restricted")
            fixture.actor.teleport(restricted)
            assertEquals(1, order.survival)
            fixture.runNextTick()
            assertEquals(1, order.survival)
            assertCreative(fixture)
        }
    }
}
