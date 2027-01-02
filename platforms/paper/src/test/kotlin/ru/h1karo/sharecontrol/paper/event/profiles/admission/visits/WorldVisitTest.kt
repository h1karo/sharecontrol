// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission.visits

import org.bukkit.GameMode
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModeFixture
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModePlayer

internal class WorldVisitTest {
    @Test
    fun returnHomeDuringCleanupKeepsCreative() {
        withActiveItem { fixture, requests ->
            val home = fixture.player.world
            fixture.actor.onUseFinished = { fixture.actor.enterWorld(home) }
            fixture.actor.enterRestrictedWorld()

            assertSame(home, fixture.player.world)
            assertCreative(fixture)
            assertTrue(requests.modes.isEmpty())
            assertTrue(fixture.actor.replies.isEmpty())
        }
    }

    @Test
    fun theOriginalVisitCannotOverrideAVetoOnReturnToTheSameWorld() {
        withActiveItem { fixture, requests ->
            requests.vetoFirst = true
            fixture.actor.onUseFinished = {
                val restricted = fixture.player.world
                fixture.actor.enterOrdinaryWorld()
                fixture.actor.enterWorld(restricted)
            }
            fixture.actor.enterRestrictedWorld()

            assertCreative(fixture)
            assertEquals(listOf(GameMode.SURVIVAL), requests.modes)
            assertEquals(1, fixture.actor.replies.size)
        }
    }

    @Test
    fun earlyReturnBeforeTheHomeListenerPreservesTheNewVisitsVeto() {
        withEarlyReturn(veto = true) { fixture, requests ->
            assertCreative(fixture)
            assertEquals(1, fixture.actor.replies.size)

            // A later independent visit to this same world still gets its own request.
            val restricted = fixture.player.world
            fixture.actor.enterOrdinaryWorld()
            fixture.actor.enterWorld(restricted)
            assertEquals(listOf(GameMode.SURVIVAL, GameMode.SURVIVAL), requests.modes)
            fixture.runNextTick()
            assertEquals(ProfileState.admitted(PlayerMode.SURVIVAL), fixture.state())
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun earlyReturnBeforeTheHomeListenerCanStillSwitchToSurvival() {
        withEarlyReturn(veto = false) { fixture, requests ->
            assertSurvival(fixture, requests)
        }
    }

    private fun withEarlyReturn(
        veto: Boolean,
        scenario: (ModeFixture, Requests) -> Unit,
    ) {
        val fixture = ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL)
        val home = fixture.player.world
        val requests = Requests()
        requests.vetoFirst = veto
        val duringReturn = mutableListOf<GameMode>()
        fixture.events.register(
            object : Listener {
                @EventHandler(priority = EventPriority.LOWEST)
                fun returnBeforeAdmission(event: PlayerChangedWorldEvent) {
                    if (event.player.world === home) {
                        fixture.actor.enterWorld(event.from)
                        duringReturn += requests.modes
                    }
                }
            },
        )
        fixture.runCase {
            fixture.events.register(requests)
            fixture.actor.activeItem = true
            fixture.actor.onUseFinished = { fixture.actor.enterWorld(home) }
            fixture.actor.enterRestrictedWorld()

            assertEquals(listOf(GameMode.SURVIVAL), duringReturn)
            assertEquals(duringReturn, requests.modes)
            scenario(fixture, requests)
        }
    }

    @Test
    fun uninterruptedVisitForcesSurvivalOnce() {
        withActiveItem { fixture, requests ->
            fixture.actor.enterRestrictedWorld()
            assertFalse(fixture.actor.activeItem)
            assertSurvival(fixture, requests)
        }
    }

    @Test
    fun anotherRestrictedVisitOwnsItsPendingSwitch() {
        withActiveItem { fixture, requests ->
            fixture.actor.onUseFinished = { fixture.actor.enterRestrictedWorld() }
            fixture.actor.enterRestrictedWorld()
            assertSurvival(fixture, requests)
        }
    }

    @Test
    fun liftingTheRestrictionDuringCleanupKeepsCreative() {
        withActiveItem { fixture, requests ->
            fixture.restrictCreativeInCurrentWorld()
            fixture.actor.onUseFinished = fixture::restoreWorldPolicy
            fixture.actor.enterOrdinaryWorld()
            assertFalse(fixture.actor.activeItem)
            assertCreative(fixture)
            assertTrue(requests.modes.isEmpty())
        }
    }

    @Test
    fun reattachingDuringCleanupEndsTheOldCheck() {
        withActiveItem { fixture, requests ->
            fixture.actor.onUseFinished = {
                fixture.continuations.detach()
                fixture.continuations.attach()
            }
            fixture.actor.enterRestrictedWorld()
            assertCreative(fixture)
            assertTrue(requests.modes.isEmpty())
        }
    }

    @Test
    fun deathDuringCleanupLeavesTheCheckToRespawn() {
        withActiveItem { fixture, requests ->
            fixture.actor.onUseFinished = { fixture.actor.dead = true }
            fixture.actor.enterRestrictedWorld()
            assertTrue(requests.modes.isEmpty())
            fixture.resetOnRespawn()
            fixture.completeRespawn()
            assertSurvival(fixture, requests)
        }
    }

    @Test
    fun reservedVisitCannotRetryAfterTheReturnVisitWasVetoed() {
        withActiveItem { fixture, requests ->
            fixture.inventoryUses.reserveUntilTickEnd(fixture.player)
            fixture.actor.enterRestrictedWorld()
            val restricted = fixture.player.world
            fixture.inventoryUses.clear()
            fixture.actor.enterOrdinaryWorld()
            requests.vetoFirst = true
            fixture.actor.enterWorld(restricted)
            assertEquals(listOf(GameMode.SURVIVAL), requests.modes)
            fixture.runNextTick()

            assertEquals(listOf(GameMode.CREATIVE), fixture.recoveries)
            assertCreative(fixture)
            assertEquals(listOf(GameMode.SURVIVAL), requests.modes)
            assertEquals(1, fixture.actor.replies.size)
        }
    }

    @Test
    fun reservedLoginStillChecksTheLatestVisit() {
        ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL, joinImmediately = false).runCase { fixture ->
            val requests = Requests()
            fixture.events.register(requests)
            fixture.actor.enterRestrictedWorld()
            fixture.inventoryUses.reserveUntilTickEnd(fixture.player)
            fixture.actor.rejoin()
            fixture.actor.enterOrdinaryWorld()
            fixture.actor.enterRestrictedWorld()
            fixture.inventoryUses.clear()
            assertTrue(requests.modes.isEmpty())
            fixture.runNextTick()

            assertEquals(listOf(GameMode.SURVIVAL), requests.modes)
            assertEquals(ProfileState.admitted(PlayerMode.SURVIVAL), fixture.state())
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun vetoedAdventureDuringCleanupOwnsTheWorldCheckUntilSettlement() {
        withActiveItem { fixture, requests ->
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.MONITOR)
                    fun veto(event: PlayerGameModeChangeEvent) {
                        if (event.newGameMode == GameMode.ADVENTURE) {
                            event.isCancelled = true
                        }
                    }
                },
            )
            fixture.actor.onUseFinished = { fixture.player.gameMode = GameMode.ADVENTURE }
            fixture.actor.enterRestrictedWorld()

            assertEquals(listOf(GameMode.ADVENTURE), requests.modes)
            val pending = checkNotNull(fixture.records.saved?.transition)
            assertEquals(PlayerMode.ADVENTURE, pending.target)
            fixture.runNextTick()
            assertEquals(listOf(GameMode.ADVENTURE, GameMode.SURVIVAL), requests.modes)
            fixture.runNextTick()
            assertEquals(ProfileState.admitted(PlayerMode.SURVIVAL), fixture.state())
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    private fun withActiveItem(scenario: (ModeFixture, Requests) -> Unit) {
        ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL).runCase { fixture ->
            val requests = Requests()
            fixture.events.register(requests)
            fixture.actor.activeItem = true
            scenario(fixture, requests)
        }
    }

    private fun assertCreative(fixture: ModeFixture) {
        assertEquals(GameMode.CREATIVE, fixture.actor.mode)
        assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), fixture.state())
        assertNull(fixture.records.saved?.transition)
        assertEquals(ModePlayer.INITIAL_EXPERIENCE, fixture.actor.experience)
        assertEquals(ModePlayer.INITIAL_SLOT, fixture.actor.slot)
        assertEquals(0, fixture.actor.inventoryWrites)
        assertFalse(fixture.hasScheduledTransition())
    }

    private fun assertSurvival(
        fixture: ModeFixture,
        requests: Requests,
    ) {
        assertEquals(listOf(GameMode.SURVIVAL), requests.modes)
        val pending = checkNotNull(fixture.records.saved?.transition)
        assertEquals(PlayerMode.SURVIVAL, pending.target)
        fixture.runNextTick()
        assertEquals(ProfileState.admitted(PlayerMode.SURVIVAL), fixture.state())
        assertNull(fixture.records.saved?.transition)
        assertEquals(1, fixture.actor.inventoryWrites)
        assertFalse(fixture.hasScheduledTransition())
    }

    private class Requests : Listener {
        val modes = mutableListOf<GameMode>()
        var vetoFirst = false

        @EventHandler(priority = EventPriority.LOW)
        fun observe(event: PlayerGameModeChangeEvent) {
            modes += event.newGameMode
            if (vetoFirst && modes.size == 1) {
                event.isCancelled = true
            }
        }
    }
}
