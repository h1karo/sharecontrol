// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import org.bukkit.GameMode
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent.Cause
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.profiles.ProfileTransition
import ru.h1karo.sharecontrol.paper.context.playerMode
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModePlayer.Companion.INITIAL_EXPERIENCE

internal class NestedAdmissionTest {
    @Test
    fun vetoedAssignmentResumesPersonalAdmission() = checkAssignment(restricted = false)

    @Test
    fun vetoedAssignmentCannotBorrowWorldSurvival() = checkAssignment(restricted = true)

    @Test
    fun successfulNestedAdventureCompletesOnlyOnce() = checkAssignment(restricted = true, vetoNested = false)

    private fun checkAssignment(
        restricted: Boolean,
        vetoNested: Boolean = true,
    ) {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
            val order = NestedSwitch(GameMode.ADVENTURE, vetoNested = vetoNested)
            rejoinWithAssignment(fixture, order, restricted)
            fixture.runNextTick()

            val expected = mutableListOf(GameMode.SURVIVAL, GameMode.ADVENTURE)
            if (vetoNested) {
                expected += GameMode.ADVENTURE
            }

            assertEquals(expected, order.requests)
            assertTrue(fixture.actor.kicks.isEmpty())
            assertApplied(fixture, GameMode.ADVENTURE)
        }
    }

    @Test
    fun vetoedPersonalAlternativeBlocksActionsEvenIfKickFails() {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
            val original = fixture.records.saved
            val order = NestedSwitch(GameMode.ADVENTURE, vetoFallback = true)
            rejoinWithAssignment(fixture, order, restricted = true)
            fixture.runNextTick()

            assertEquals(listOf(GameMode.SURVIVAL, GameMode.ADVENTURE, GameMode.ADVENTURE), order.requests)
            assertEquals(1, fixture.actor.kicks.size)
            assertTrue(fixture.state().pendingOrQuarantined)
            assertFalse(fixture.records.quarantined)
            assertEquals(original, fixture.records.saved)
            assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
            assertEquals(0, fixture.actor.inventoryWrites)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun vetoFromPreviousLoginCannotRefuseTheReplacementSession() {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
            val order = NestedSwitch(GameMode.ADVENTURE)
            rejoinWithAssignment(fixture, order)
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.HIGH)
                    fun replace(event: PlayerGameModeChangeEvent) {
                        event.isCancelled = true
                        fixture.actor.disconnect()
                        fixture.denied.clear()
                        fixture.actor.rejoin()
                    }
                },
            )
            fixture.runNextTick()

            assertEquals(3, order.requests.size)
            assertTrue(fixture.actor.kicks.isEmpty())
            assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), fixture.state())
            assertTrue(fixture.recoveries.isEmpty())
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun failedRollbackKeepsTheJournalAndPreventsPersonalAndWorldFallbacks() {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
            val order = NestedSwitch(GameMode.ADVENTURE)
            rejoinWithAssignment(fixture, order, restricted = true)
            val prepared = fixture.records.saved
            fixture.records.failWrites = true
            fixture.runNextTick()

            assertTrue(fixture.records.quarantined)
            assertEquals(prepared, fixture.records.saved)
            assertTrue(fixture.state().pendingOrQuarantined)
            assertEquals(listOf(GameMode.SURVIVAL, GameMode.ADVENTURE, GameMode.SPECTATOR), order.requests)
            assertEquals(0, fixture.actor.inventoryWrites)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun respawnResumesPersonalAdmissionBeforeTheOriginalTick() {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
            val order = NestedSwitch(GameMode.ADVENTURE)
            rejoinWithAssignment(fixture, order, restricted = true)
            fixture.profiles.beginRespawn(fixture.player)
            fixture.completeRespawn()
            val settled = fixture.records.saved
            assertEquals(ProfileState.admitted(PlayerMode.ADVENTURE), fixture.state())

            fixture.runNextTick()

            assertEquals(settled, fixture.records.saved)
            assertEquals(listOf(GameMode.SURVIVAL, GameMode.ADVENTURE, GameMode.ADVENTURE), order.requests)
            assertApplied(fixture, GameMode.ADVENTURE)
        }
    }

    @Test
    fun detachingDuringPersonalFallbackInvalidatesItsRefusal() = checkDetachedFallback(reattach = false)

    @Test
    fun reattachingDuringPersonalFallbackCannotReviveItsRefusal() = checkDetachedFallback(reattach = true)

    private fun checkDetachedFallback(reattach: Boolean) {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
            val original = fixture.records.saved
            val order = NestedSwitch(GameMode.ADVENTURE)
            rejoinWithAssignment(fixture, order, restricted = true)
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.HIGH)
                    fun stop(event: PlayerGameModeChangeEvent) {
                        event.isCancelled = true
                        fixture.continuations.detach()
                        fixture.enabled = false
                        if (reattach) {
                            fixture.enabled = true
                            fixture.continuations.attach()
                        }
                    }
                },
            )
            fixture.runNextTick()

            assertEquals(listOf(GameMode.SURVIVAL, GameMode.ADVENTURE, GameMode.ADVENTURE), order.requests)
            assertTrue(fixture.actor.kicks.isEmpty())
            assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), fixture.state())
            assertEquals(original, fixture.records.saved)
            assertTrue(fixture.recoveries.isEmpty())
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun detachAfterBindingStillCommitsThePersonalSwitch() = checkBoundSwitch(veto = false)

    @Test
    fun detachAfterBindingRollsBackWithoutRefusingThePlayer() = checkBoundSwitch(veto = true)

    private fun checkBoundSwitch(veto: Boolean) {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
            val original = fixture.records.saved
            val order = NestedSwitch(GameMode.ADVENTURE, vetoFallback = veto)
            rejoinWithAssignment(fixture, order, restricted = true)
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.MONITOR)
                    fun stop(event: PlayerGameModeChangeEvent) {
                        assertEquals(veto, event.isCancelled)
                        assertEquals(PlayerMode.ADVENTURE, checkNotNull(fixture.records.saved?.transition).target)
                        fixture.continuations.detach()
                    }
                },
            )
            fixture.runNextTick()

            assertEquals(listOf(GameMode.SURVIVAL, GameMode.ADVENTURE, GameMode.ADVENTURE), order.requests)
            assertTrue(fixture.actor.kicks.isEmpty())
            assertTrue(fixture.recoveries.isEmpty())
            assertFalse(fixture.hasScheduledTransition())

            if (veto) {
                assertEquals(original, fixture.records.saved)
                assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
                assertEquals(0, fixture.actor.inventoryWrites)
            } else {
                assertApplied(fixture, GameMode.ADVENTURE)
            }
        }
    }

    private fun rejoinWithAssignment(
        fixture: ModeFixture,
        order: NestedSwitch,
        restricted: Boolean = false,
    ) {
        fixture.actor.disconnect()
        if (restricted) {
            fixture.restrictCreativeInCurrentWorld()
        }

        fixture.denied += setOf(PlayerMode.CREATIVE, PlayerMode.SURVIVAL)
        assertFalse(fixture.actor.changeMode(GameMode.SURVIVAL, Cause.DEFAULT_GAMEMODE))
        assertFalse(fixture.state().ready)
        fixture.events.register(order)
        fixture.actor.rejoin()
        assertPending(fixture, order, GameMode.ADVENTURE)
    }

    @Test
    fun vetoedNestedSurvivalDoesNotRepeatWorldFallback() {
        ModeFixture(GameMode.CREATIVE, initialWorld = "restricted", joinImmediately = false).runCase { fixture ->
            val order = NestedSwitch(GameMode.SURVIVAL)
            fixture.events.register(order)
            fixture.actor.rejoin()
            assertPending(fixture, order, GameMode.SURVIVAL)
            fixture.runNextTick()

            assertEquals(listOf(GameMode.SURVIVAL, GameMode.SURVIVAL), order.requests)
            assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), fixture.state())
            assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
            assertEquals(0, fixture.actor.inventoryWrites)
            assertNull(fixture.records.saved?.transition)
            assertTrue(fixture.actor.kicks.isEmpty())
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun differentWorldGetsItsOwnFallbackAfterNestedSurvival() {
        ModeFixture(GameMode.CREATIVE, joinImmediately = false).runCase { fixture ->
            fixture.restrictCreativeInCurrentWorld()
            val order = NestedSwitch(GameMode.SURVIVAL)
            fixture.events.register(order)
            fixture.actor.rejoin()
            assertPending(fixture, order, GameMode.SURVIVAL)
            fixture.actor.enterRestrictedWorld()
            fixture.denied += PlayerMode.SURVIVAL
            assertFreshFallback(fixture, order, GameMode.SURVIVAL)
        }
    }

    @Test
    fun independentNestedAdventureChecksTheWorldWithoutPersonalSurvival() {
        ModeFixture(GameMode.CREATIVE, initialWorld = "restricted", joinImmediately = false).runCase { fixture ->
            fixture.denied += PlayerMode.SURVIVAL
            val order = NestedSwitch(GameMode.ADVENTURE)
            fixture.events.register(order)
            fixture.actor.rejoin()
            assertPending(fixture, order, GameMode.ADVENTURE)
            assertFreshFallback(fixture, order, GameMode.ADVENTURE)
        }
    }

    @Test
    fun returningToTheSameWorldDuringSettlementStartsANewVisit() {
        ModeFixture(GameMode.CREATIVE, joinImmediately = false).runCase { fixture ->
            fixture.restrictCreativeInCurrentWorld()
            val original = fixture.player.world
            val order = NestedSwitch(GameMode.SURVIVAL)
            fixture.events.register(order)
            fixture.actor.rejoin()
            assertPending(fixture, order, GameMode.SURVIVAL)
            fixture.actor.enterRestrictedWorld()
            fixture.actor.enterWorld(original)
            assertFreshFallback(fixture, order, GameMode.SURVIVAL)
        }
    }

    @Test
    fun cancelledKickKeepsVetoedNestedJournalUntilRollback() = checkRefusal(vetoNested = true)

    @Test
    fun cancelledKickKeepsSuccessfulNestedJournalUntilCommit() = checkRefusal(vetoNested = false)

    @Test
    fun quitSettlesNestedJournalBeforeRejoinDespiteAdmissionDenial() = checkRefusal(vetoNested = true, quit = true)

    @Test
    fun deathDuringNestedPersonalVetoDefersRefusalUntilRespawn() {
        ModeFixture(GameMode.CREATIVE, deniedMode = PlayerMode.CREATIVE, joinImmediately = false).runCase { fixture ->
            val order = NestedSwitch(GameMode.ADVENTURE)
            fixture.events.register(order)
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.HIGHEST)
                    fun die(event: PlayerGameModeChangeEvent) {
                        if (event.newGameMode == GameMode.ADVENTURE) {
                            fixture.actor.dead = true
                        }
                    }
                },
            )
            fixture.actor.rejoin()
            fixture.runNextTick()
            assertPending(fixture, order, GameMode.ADVENTURE)

            fixture.actor.dead = false
            fixture.completeRespawn()

            assertEquals(1, fixture.actor.kicks.size)
            assertTrue(fixture.state().pendingOrQuarantined)
            assertNull(fixture.records.saved?.transition)
            assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
            assertEquals(0, fixture.actor.inventoryWrites)
        }
    }

    private fun checkRefusal(
        vetoNested: Boolean,
        quit: Boolean = false,
    ) {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
            fixture.actor.disconnect()
            val original = fixture.records.saved
            fixture.denied += PlayerMode.CREATIVE
            val order = NestedSwitch(GameMode.ADVENTURE, vetoNested = vetoNested)
            fixture.events.register(order)
            fixture.actor.rejoin()
            assertEquals(1, fixture.actor.kicks.size)
            assertTrue(fixture.state().pendingOrQuarantined)
            assertEquals(PlayerMode.ADVENTURE, checkNotNull(fixture.records.saved?.transition).target)
            assertEquals(0, fixture.actor.inventoryWrites)

            if (quit) {
                fixture.actor.disconnect()
                assertEquals(original, fixture.records.saved)
                fixture.denied.clear()
                fixture.actor.rejoin()
            }

            fixture.runNextTick()
            assertNull(fixture.records.saved?.transition)
            assertEquals(!quit, fixture.state().pendingOrQuarantined)
            assertEquals(1, fixture.actor.kicks.size)
            assertEquals(listOf(GameMode.SURVIVAL, GameMode.ADVENTURE), order.requests)
            assertFalse(fixture.hasScheduledTransition())

            if (vetoNested) {
                assertEquals(original, fixture.records.saved)
                assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
                assertEquals(0, fixture.actor.inventoryWrites)
            } else {
                assertCommittedAdventure(fixture)
            }
        }
    }

    private fun assertCommittedAdventure(fixture: ModeFixture) {
        val saved = checkNotNull(fixture.records.saved)
        assertEquals(PlayerMode.ADVENTURE, saved.activeMode)
        assertEquals(INITIAL_EXPERIENCE, saved.inactive.getValue(PlayerMode.CREATIVE).totalExperience)
        assertEquals(1, fixture.actor.inventoryWrites)
    }

    private fun assertFreshFallback(
        fixture: ModeFixture,
        order: NestedSwitch,
        nested: GameMode,
    ) {
        fixture.runNextTick()
        assertEquals(listOf(GameMode.SURVIVAL, nested, GameMode.SURVIVAL), order.requests)
        assertEquals(PlayerMode.SURVIVAL, checkNotNull(fixture.records.saved?.transition).target)
        assertEquals(0, fixture.actor.inventoryWrites)
        fixture.runNextTick()
        assertApplied(fixture, GameMode.SURVIVAL)
    }

    private fun assertPending(
        fixture: ModeFixture,
        order: NestedSwitch,
        nested: GameMode,
    ) {
        assertEquals(listOf(GameMode.SURVIVAL, nested), order.requests)
        assertTrue(fixture.state().pendingOrQuarantined)
        val pending = checkNotNull(fixture.records.saved?.transition)
        assertEquals(ProfileTransition.Phase.PREPARED, pending.phase)
        assertEquals(nested.playerMode(), pending.target)
        assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
        assertEquals(0, fixture.actor.inventoryWrites)
        assertTrue(fixture.actor.kicks.isEmpty())
    }

    private fun assertApplied(
        fixture: ModeFixture,
        mode: GameMode,
    ) {
        assertEquals(ProfileState.admitted(mode.playerMode()), fixture.state())
        assertEquals(1, fixture.actor.inventoryWrites)
        assertEquals(0, fixture.actor.experience)
        val saved = checkNotNull(fixture.records.saved)
        assertNull(saved.transition)
        assertEquals(INITIAL_EXPERIENCE, saved.inactive.getValue(PlayerMode.CREATIVE).totalExperience)
        assertFalse(fixture.hasScheduledTransition())
    }

    private class NestedSwitch(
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
}
