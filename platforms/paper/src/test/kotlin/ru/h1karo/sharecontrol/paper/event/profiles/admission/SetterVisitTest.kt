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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.profiles.ProfileTransition

internal class SetterVisitTest {
    @Test
    fun vetoBeforePreparationSurvivesTheEarlierSetter() = redirect(Veto.EARLY)

    @Test
    fun vetoAfterPreparationSurvivesTheEarlierSetter() = redirect(Veto.PREPARED)

    @Test
    fun newVisitCanApplyItsOwnFallback() = redirect(Veto.NONE)

    @Test
    fun returningHomeBeforePreparationLeavesNoJournal() {
        ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL).runCase { fixture ->
            val home = fixture.player.world
            val order = Transfer(Veto.NONE) { fixture.actor.enterWorld(home) }
            fixture.events.register(order)
            fixture.actor.enterRestrictedWorld()
            assertEquals(1, order.requests.size)
            assertTrue(order.requests.first().isCancelled)
            assertCreative(fixture)
        }
    }

    private fun redirect(veto: Veto) {
        ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL).runCase { fixture ->
            val order = Transfer(veto) { fixture.actor.enterRestrictedWorld() }
            fixture.events.register(order)
            fixture.actor.enterRestrictedWorld()
            assertTrue(order.requests.first().isCancelled)
            if (fixture.hasScheduledTransition()) {
                fixture.runNextTick()
            }
            assertEquals(2, order.requests.size)
            if (veto == Veto.NONE) {
                assertSurvival(fixture)
            } else {
                assertCreative(fixture)
                assertEquals(1, fixture.actor.replies.size)
            }
        }
    }

    @Test
    fun nestedRequestStillNeedsPersonalPermission() = nested(allowed = false, veto = false)

    @Test
    fun nestedPersonalSurvivalCanApplyInTheNewVisit() = nested(allowed = true, veto = false)

    @Test
    fun vetoedPersonalSurvivalCannotRestartTheNewFallback() = nested(allowed = true, veto = true)

    private fun nested(
        allowed: Boolean,
        veto: Boolean,
    ) {
        val denied = if (allowed) null else PlayerMode.SURVIVAL
        ModeFixture(GameMode.CREATIVE, denied).runCase { fixture ->
            val order =
                Transfer(Veto.EARLY) { event ->
                    event.isCancelled = true
                    fixture.actor.enterRestrictedWorld()
                    fixture.player.gameMode = GameMode.SURVIVAL
                }
            fixture.events.register(order)
            if (veto) {
                fixture.events.register(VetoPrepared(fixture))
            }

            fixture.actor.enterRestrictedWorld()
            if (allowed) {
                val transition = checkNotNull(fixture.records.saved?.transition)
                assertEquals(ProfileTransition.Phase.PREPARED, transition.phase)
                fixture.runNextTick()
            }
            assertEquals(3, order.requests.size)
            if (allowed && !veto) {
                assertSurvival(fixture)
            } else {
                assertCreative(fixture)
            }
        }
    }

    @Test
    fun personalVetoBeforeArrivalLeavesTheFirstFallbackToSettlement() = beforeFallback(duringCleanup = false)

    @Test
    fun personalVetoDuringCleanupLeavesTheFirstFallbackToSettlement() = beforeFallback(duringCleanup = true)

    private fun beforeFallback(duringCleanup: Boolean) {
        val fixture = ModeFixture(GameMode.CREATIVE)
        val restricted = fixture.actor.createWorld("restricted")
        val home = fixture.player.world
        fixture.events.register(
            object : Listener {
                @EventHandler(priority = EventPriority.LOWEST)
                fun beforeArrival(event: PlayerChangedWorldEvent) {
                    if (event.player.world.uid != restricted.uid) {
                        return
                    }

                    if (duringCleanup) {
                        fixture.actor.activeItem = true
                        fixture.actor.onUseFinished = { fixture.player.gameMode = GameMode.SURVIVAL }
                    } else {
                        val from = Location(restricted, 0.0, 64.0, 0.0)
                        val to = Location(home, 0.0, 64.0, 0.0)
                        val cause = PlayerTeleportEvent.TeleportCause.PLUGIN
                        val cancelled = PlayerTeleportEvent(event.player, from, to, cause)
                        cancelled.isCancelled = true
                        fixture.events.dispatch(cancelled)
                        fixture.player.gameMode = GameMode.SURVIVAL
                    }
                }
            },
        )
        fixture.runCase {
            val order = Transfer(Veto.NONE) { fixture.actor.enterWorld(restricted) }
            fixture.events.register(order)
            fixture.events.register(VetoPrepared(fixture))
            fixture.actor.enterRestrictedWorld()
            assertEquals(2, order.requests.size)
            assertTrue(order.requests.all { request -> request.isCancelled })
            val transition = checkNotNull(fixture.records.saved?.transition)
            assertEquals(ProfileTransition.Phase.PREPARED, transition.phase)
            fixture.denied += PlayerMode.SURVIVAL
            fixture.runNextTick()
            assertEquals(3, order.requests.size)
            fixture.runNextTick()
            assertSurvival(fixture)
        }
    }

    @Test
    fun ordinarySwitchAfterDispatchStillChecksTheWorldAtSettlement() {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
            val order =
                Transfer(Veto.EARLY) { event ->
                    event.isCancelled = true
                    fixture.actor.enterRestrictedWorld()
                }
            fixture.events.register(order)
            fixture.actor.enterRestrictedWorld()
            fixture.events.register(VetoPrepared(fixture))
            fixture.player.gameMode = GameMode.SURVIVAL
            assertEquals(3, order.requests.size)
            fixture.runNextTick()
            assertEquals(4, order.requests.size)
            fixture.runNextTick()
            assertSurvival(fixture)
        }
    }

    private fun assertCreative(fixture: ModeFixture) {
        assertFalse(fixture.hasScheduledTransition())
        assertNull(fixture.records.saved?.transition)
        assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), fixture.state())
        assertEquals(GameMode.CREATIVE, fixture.actor.mode)
        assertEquals(0, fixture.actor.inventoryWrites)
    }

    private fun assertSurvival(fixture: ModeFixture) {
        assertFalse(fixture.hasScheduledTransition())
        assertNull(fixture.records.saved?.transition)
        assertEquals(ProfileState.admitted(PlayerMode.SURVIVAL), fixture.state())
        assertEquals(GameMode.SURVIVAL, fixture.actor.mode)
        assertEquals(1, fixture.actor.inventoryWrites)
    }

    private enum class Veto { EARLY, PREPARED, NONE }

    private class Transfer(
        private val veto: Veto,
        private val move: (PlayerGameModeChangeEvent) -> Unit,
    ) : Listener {
        val requests = mutableListOf<PlayerGameModeChangeEvent>()

        @EventHandler(priority = EventPriority.LOW)
        fun onRequest(event: PlayerGameModeChangeEvent) {
            assertEquals(GameMode.SURVIVAL, event.newGameMode)
            assertEquals(PlayerGameModeChangeEvent.Cause.PLUGIN, event.cause)
            requests += event
            if (requests.size == 1) {
                move(event)
            } else if (requests.size == 2 && veto == Veto.EARLY) {
                event.isCancelled = true
            }
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        fun afterPreparation(event: PlayerGameModeChangeEvent) {
            if (veto == Veto.PREPARED && requests.getOrNull(1) === event) {
                assertFalse(event.isCancelled)
                event.isCancelled = true
            }
        }
    }

    private class VetoPrepared(
        private val fixture: ModeFixture,
    ) : Listener {
        private var vetoed = false

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun vetoOnce(event: PlayerGameModeChangeEvent) {
            if (!vetoed) {
                val transition = checkNotNull(fixture.records.saved?.transition)
                assertEquals(ProfileTransition.Phase.PREPARED, transition.phase)
                vetoed = true
                event.isCancelled = true
            }
        }
    }
}
