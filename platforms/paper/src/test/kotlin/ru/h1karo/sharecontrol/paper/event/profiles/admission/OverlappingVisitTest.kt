// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.profiles.ProfileTransition

internal class OverlappingVisitTest {
    @Test
    fun earlyVetoInThirdWorldSurvivesOlderArrival() = redirect(Veto.EARLY)

    @Test
    fun preparedVetoInThirdWorldSurvivesSettlement() = redirect(Veto.PREPARED)

    @Test
    fun thirdWorldCanAdmitSurvival() = redirect(Veto.NONE)

    @Test
    fun twoOlderArrivalsCannotOverrideTheInnermostVeto() = redirect(Veto.EARLY, extraHop = true)

    private fun redirect(
        veto: Veto,
        extraHop: Boolean = false,
    ) {
        val fixture = ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL)
        val home = fixture.player.world
        val order = Requests(veto)
        fixture.events.register(
            object : Listener {
                @EventHandler(priority = EventPriority.LOWEST)
                fun redirectBeforeAdmission(event: PlayerChangedWorldEvent) {
                    if (order.survival > 0) {
                        return
                    }

                    if (event.player.world === home && extraHop) {
                        fixture.actor.enterOrdinaryWorld()
                    } else if (event.player.world.name == "ordinary") {
                        fixture.actor.enterRestrictedWorld()
                        assertEquals(1, order.survival)
                    }
                }
            },
        )
        fixture.runCase {
            fixture.events.register(order)
            fixture.actor.activeItem = true
            fixture.actor.onUseFinished = {
                val first = fixture.player.world.uid
                fixture.actor.enterWorld(home)
                assertNotEquals(first, fixture.player.world.uid)
                assertNotEquals(home.uid, fixture.player.world.uid)
            }
            fixture.actor.enterRestrictedWorld()
            checkSettlement(fixture, order, veto)
        }
    }

    private fun checkSettlement(
        fixture: ModeFixture,
        order: Requests,
        veto: Veto,
    ) {
        assertEquals(1, order.survival)
        if (veto != Veto.EARLY) {
            assertPrepared(fixture, PlayerMode.SURVIVAL)
            fixture.runNextTick()
        }

        assertEquals(1, order.survival)
        if (veto != Veto.NONE) {
            assertCreative(fixture)
            val restricted = fixture.player.world
            fixture.actor.enterOrdinaryWorld()
            fixture.actor.enterWorld(restricted)
            assertEquals(2, order.survival)
            fixture.runNextTick()
        }

        assertSurvival(fixture)
    }

    @Test
    fun respawnSettlesAdventureBeforeItsTickAndKeepsTheEarlyVeto() = settleAdventure(tickFirst = false)

    @Test
    fun tickWhileDeadLeavesTheAdventureCheckToRespawn() = settleAdventure(tickFirst = true)

    private fun settleAdventure(tickFirst: Boolean) {
        ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL).runCase { fixture ->
            fixture.registerDeathListener()
            val order = Requests(Veto.EARLY)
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
            val order = Requests(Veto.EARLY)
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
            val order = Requests(Veto.EARLY)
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
        val order = Requests(Veto.EARLY)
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
            val from = Location(fixture.player.world, 0.0, 64.0, 0.0)
            val to = Location(restricted, 0.0, 64.0, 0.0)
            val teleport = PlayerTeleportEvent(fixture.player, from, to, PlayerTeleportEvent.TeleportCause.PLUGIN)
            fixture.events.dispatch(teleport)
            assertFalse(teleport.isCancelled)
            fixture.actor.enterWorld(restricted)
            assertEquals(1, order.survival)
            fixture.runNextTick()
            assertEquals(1, order.survival)
            assertCreative(fixture)
        }
    }

    private fun assertPrepared(
        fixture: ModeFixture,
        target: PlayerMode,
    ) {
        val transition = checkNotNull(fixture.records.saved?.transition)
        assertEquals(ProfileTransition.Phase.PREPARED, transition.phase)
        assertEquals(target, transition.target)
        assertFalse(fixture.state().ready)
    }

    private fun assertCreative(fixture: ModeFixture) {
        assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), fixture.state())
        assertNull(fixture.records.saved?.transition)
        assertEquals(ModePlayer.INITIAL_EXPERIENCE, fixture.actor.experience)
        assertEquals(ModePlayer.INITIAL_SLOT, fixture.actor.slot)
        assertEquals(0, fixture.actor.inventoryWrites)
        assertEquals(1, fixture.actor.replies.size)
        assertFalse(fixture.hasScheduledTransition())
    }

    private fun assertSurvival(fixture: ModeFixture) {
        assertEquals(ProfileState.admitted(PlayerMode.SURVIVAL), fixture.state())
        assertNull(fixture.records.saved?.transition)
        assertEquals(1, fixture.actor.inventoryWrites)
        assertFalse(fixture.hasScheduledTransition())
    }

    private enum class Veto { EARLY, PREPARED, NONE }

    private class Requests(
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
    }
}
