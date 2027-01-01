// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import org.bukkit.GameMode
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent.Cause
import org.bukkit.event.player.PlayerJoinEvent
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
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModePlayer.Companion.INITIAL_LEVEL
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModePlayer.Companion.INITIAL_SLOT

internal class ProfileLoginTest {
    @Test
    fun waitsForJoinPermissionsBeforeExposingTheAssignedInventory() {
        ModeFixture(GameMode.CREATIVE, joinImmediately = false).runCase { fixture ->
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.NORMAL)
                    fun deny(event: PlayerJoinEvent) {
                        assertEquals(fixture.player, event.player)
                        assertTrue(fixture.state().pendingOrQuarantined)
                        assertFalse(fixture.state().ready)
                        fixture.denied += PlayerMode.CREATIVE
                    }
                },
            )
            fixture.actor.rejoin()

            assertEquals(GameMode.SURVIVAL, fixture.actor.mode)
            assertTrue(fixture.state().ready)
            assertEquals(0, fixture.actor.experience)
            val source = checkNotNull(fixture.records.saved).inactive.getValue(PlayerMode.CREATIVE)
            assertEquals(INITIAL_EXPERIENCE, source.totalExperience)
        }
    }

    @Test
    fun firstJoinWithoutAModeEventMovesDeniedCreativeThroughTheJournal() {
        ModeFixture(GameMode.CREATIVE, deniedMode = PlayerMode.CREATIVE).runCase { fixture ->
            val saved = checkNotNull(fixture.records.saved)
            assertEquals(PlayerMode.SURVIVAL, saved.activeMode)
            assertNull(saved.transition)
            assertEquals(INITIAL_EXPERIENCE, saved.inactive.getValue(PlayerMode.CREATIVE).totalExperience)
            assertEquals(0, fixture.actor.experience)
            assertEquals(1, fixture.actor.inventoryWrites)

            fixture.denied.clear()
            assertTrue(fixture.actor.changeMode(GameMode.CREATIVE, Cause.COMMAND))
            fixture.runNextTick()
            assertEquals(INITIAL_LEVEL, fixture.actor.level)
            assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
            assertEquals(INITIAL_SLOT, fixture.actor.slot)
        }
    }

    @Test
    fun choosesAdventureThenSpectatorAndNeverGrantsCreativeAsFallback() {
        val denied = mutableSetOf(PlayerMode.SURVIVAL)
        ModeFixture(GameMode.SURVIVAL, denied = denied).runCase { fixture ->
            assertEquals(GameMode.ADVENTURE, fixture.actor.mode)
            fixture.actor.disconnect()
            denied += PlayerMode.ADVENTURE
            fixture.actor.rejoin()
            assertEquals(GameMode.SPECTATOR, fixture.actor.mode)
            assertFalse(fixture.state().pendingOrQuarantined)

            fixture.actor.disconnect()
            denied += PlayerMode.SPECTATOR
            fixture.actor.rejoin()
            assertEquals(1, fixture.actor.kicks.size)
            assertTrue(fixture.state().pendingOrQuarantined)
            assertFalse(fixture.records.quarantined)

            fixture.actor.disconnect()
            denied -= PlayerMode.SURVIVAL
            fixture.actor.rejoin()
            assertEquals(GameMode.SURVIVAL, fixture.actor.mode)
            assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
        }
    }

    @Test
    fun cancelledLoginFallbackKeepsTheDeniedSourceAndRefusesAdmission() {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
            fixture.actor.disconnect()
            val original = fixture.records.saved
            fixture.denied += PlayerMode.CREATIVE
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.HIGHEST)
                    fun veto(event: PlayerGameModeChangeEvent) {
                        event.isCancelled = true
                    }
                },
            )
            fixture.actor.rejoin()

            assertEquals(original, fixture.records.saved)
            assertEquals(GameMode.CREATIVE, fixture.actor.mode)
            assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
            assertEquals(0, fixture.actor.inventoryWrites)
            assertEquals(1, fixture.actor.kicks.size)
            assertTrue(fixture.state().pendingOrQuarantined)
        }
    }

    @Test
    fun restrictedFirstJoinRefusesDeniedCreativeWhenSelectedSurvivalIsVetoed() {
        ModeFixture(
            GameMode.CREATIVE,
            deniedMode = PlayerMode.CREATIVE,
            initialWorld = "restricted",
            joinImmediately = false,
        ).runCase { fixture ->
            val requests = mutableListOf<GameMode>()
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.HIGHEST)
                    fun veto(event: PlayerGameModeChangeEvent) {
                        requests += event.newGameMode
                        event.isCancelled = true
                    }
                },
            )
            fixture.actor.rejoin()

            assertEquals(listOf(GameMode.SURVIVAL), requests)
            assertEquals(1, fixture.actor.kicks.size)
            assertTrue(fixture.state().pendingOrQuarantined)
            assertFalse(fixture.records.quarantined)
            assertEquals(PlayerMode.CREATIVE, fixture.records.saved?.activeMode)
            assertNull(fixture.records.saved?.transition)
            assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
            assertEquals(0, fixture.actor.inventoryWrites)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun aWorldChangeInsideLoginCannotForceDeniedSurvivalBeforeAdventure() {
        ModeFixture(
            GameMode.CREATIVE,
            denied = mutableSetOf(PlayerMode.CREATIVE, PlayerMode.SURVIVAL),
            joinImmediately = false,
        ).runCase { fixture ->
            val requests = mutableListOf<GameMode>()
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.LOWEST)
                    fun enterWorld(event: PlayerGameModeChangeEvent) {
                        requests += event.newGameMode
                        if (event.newGameMode == GameMode.ADVENTURE) {
                            fixture.actor.enterRestrictedWorld()
                        }
                    }
                },
            )
            fixture.actor.rejoin()

            assertEquals(listOf(GameMode.ADVENTURE), requests)
            assertEquals(GameMode.ADVENTURE, fixture.actor.mode)
            assertTrue(fixture.actor.kicks.isEmpty())
            val source = checkNotNull(fixture.records.saved).inactive.getValue(PlayerMode.CREATIVE)
            assertEquals(INITIAL_EXPERIENCE, source.totalExperience)
        }
    }

    @Test
    fun restrictedFirstJoinUsesAdventureWhenBothCreativeAndSurvivalAreDenied() {
        ModeFixture(
            GameMode.CREATIVE,
            denied = mutableSetOf(PlayerMode.CREATIVE, PlayerMode.SURVIVAL),
            initialWorld = "restricted",
        ).runCase { fixture ->
            assertEquals(GameMode.ADVENTURE, fixture.actor.mode)
            assertTrue(fixture.actor.kicks.isEmpty())
            val source = checkNotNull(fixture.records.saved).inactive.getValue(PlayerMode.CREATIVE)
            assertEquals(INITIAL_EXPERIENCE, source.totalExperience)
        }
    }

    @Test
    fun restrictedFirstJoinWithNoPermittedAlternativePreservesCreativeAndRefusesEntry() {
        ModeFixture(
            GameMode.CREATIVE,
            denied = PlayerMode.entries.toMutableSet(),
            initialWorld = "restricted",
        ).runCase { fixture ->
            assertEquals(1, fixture.actor.kicks.size)
            assertTrue(fixture.state().pendingOrQuarantined)
            assertEquals(PlayerMode.CREATIVE, fixture.records.saved?.activeMode)
            assertNull(fixture.records.saved?.transition)
            assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
            assertEquals(0, fixture.actor.inventoryWrites)
        }
    }

    @Test
    fun vetoedWorldFallbackLeavesNestedAdventurePendingUntilItsOwnTick() {
        verifyNestedMode(GameMode.ADVENTURE)
    }

    @Test
    fun vetoedWorldFallbackLeavesNestedSurvivalPendingUntilItsOwnTick() {
        verifyNestedMode(GameMode.SURVIVAL)
    }

    private fun verifyNestedMode(nested: GameMode) {
        ModeFixture(GameMode.CREATIVE, initialWorld = "restricted", joinImmediately = false).runCase { fixture ->
            val requests = mutableListOf<GameMode>()
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.HIGH)
                    fun veto(event: PlayerGameModeChangeEvent) {
                        requests += event.newGameMode
                        if (requests.size == 1 && event.newGameMode == GameMode.SURVIVAL) {
                            event.isCancelled = true
                            event.player.gameMode = nested
                        }
                    }
                },
            )
            fixture.actor.rejoin()

            assertEquals(listOf(GameMode.SURVIVAL, nested), requests)
            assertEquals(nested, fixture.actor.mode)
            assertEquals(0, fixture.actor.inventoryWrites)
            assertTrue(fixture.hasScheduledTransition())
            assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
            assertTrue(fixture.state().pendingOrQuarantined)
            val pending = checkNotNull(fixture.records.saved?.transition)
            assertEquals(ProfileTransition.Phase.PREPARED, pending.phase)
            assertEquals(nested.playerMode(), pending.target)

            fixture.runNextTick()

            assertEquals(ProfileState.admitted(nested.playerMode()), fixture.state())
            assertEquals(1, fixture.actor.inventoryWrites)
            assertEquals(0, fixture.actor.experience)
            val saved = checkNotNull(fixture.records.saved)
            assertNull(saved.transition)
            assertEquals(pending.generation, saved.generation)
            assertEquals(INITIAL_EXPERIENCE, saved.inactive.getValue(PlayerMode.CREATIVE).totalExperience)
            assertEquals(listOf(nested), fixture.recoveries)
            assertFalse(fixture.hasScheduledTransition())
            assertTrue(fixture.actor.kicks.isEmpty())
        }
    }

    @Test
    fun reopenedWorldFallbackKeepsItsSurvivalExceptionAwayFromTheNestedRequest() {
        ModeFixture(
            GameMode.CREATIVE,
            deniedMode = PlayerMode.SURVIVAL,
            initialWorld = "restricted",
            joinImmediately = false,
        ).runCase { fixture ->
            var outer: PlayerGameModeChangeEvent? = null
            var nestedMode: GameMode? = null
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.HIGH)
                    fun veto(event: PlayerGameModeChangeEvent) {
                        if (outer == null && event.newGameMode == GameMode.SURVIVAL) {
                            outer = event
                            event.isCancelled = true
                            event.player.gameMode = GameMode.SURVIVAL
                            nestedMode = event.player.gameMode
                        }
                    }

                    @EventHandler(priority = EventPriority.HIGHEST)
                    fun reopen(event: PlayerGameModeChangeEvent) {
                        if (event === outer) {
                            event.isCancelled = false
                        }
                    }
                },
            )
            fixture.actor.rejoin()

            assertEquals(GameMode.CREATIVE, nestedMode)
            assertEquals(GameMode.SURVIVAL, fixture.actor.mode)
            assertEquals(ProfileState.admitted(PlayerMode.SURVIVAL), fixture.state())
            assertEquals(1, fixture.actor.inventoryWrites)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun firstObservedNestedSurvivalConsumesTheExceptionEvenWhenAlreadyCancelled() {
        checkSingleException(nestAtLowest = true, cancelAt = EventPriority.LOWEST)
    }

    @Test
    fun firstObservedNestedSurvivalConsumesTheExceptionEvenWhenVetoedAtHigh() {
        checkSingleException(nestAtLowest = true, cancelAt = EventPriority.HIGH)
    }

    @Test
    fun alreadyCancelledWorldFallbackCannotLendItsExceptionToALaterMonitor() {
        checkSingleException(nestAtLowest = false, cancelAt = EventPriority.LOWEST)
    }

    @Test
    fun vetoedWorldFallbackCannotLendItsExceptionToALaterMonitor() {
        checkSingleException(nestAtLowest = false, cancelAt = EventPriority.HIGH)
    }

    private fun checkSingleException(
        nestAtLowest: Boolean,
        cancelAt: EventPriority,
    ) {
        val login =
            ModeFixture(
                GameMode.CREATIVE,
                deniedMode = PlayerMode.SURVIVAL,
                initialWorld = "restricted",
                joinImmediately = false,
            )
        val veto = FirstObservedVeto(nestAtLowest, cancelAt)
        login.events.register(veto)
        login.runCase { fixture ->
            if (!nestAtLowest) {
                fixture.events.register(veto.lateRetry)
            }

            fixture.actor.rejoin()

            assertEquals(listOf(GameMode.SURVIVAL, GameMode.SURVIVAL), veto.requests.map { it.newGameMode })
            assertTrue(veto.requests.all { it.isCancelled })
            assertEquals(GameMode.CREATIVE, fixture.actor.mode)
            assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), fixture.state())
            val saved = checkNotNull(fixture.records.saved)
            assertEquals(PlayerMode.CREATIVE, saved.activeMode)
            assertNull(saved.transition)
            assertEquals(INITIAL_SLOT, fixture.actor.slot)
            assertEquals(INITIAL_LEVEL, fixture.actor.level)
            assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
            assertEquals(0, fixture.actor.inventoryWrites)
            assertFalse(fixture.hasScheduledTransition())
            assertTrue(fixture.actor.kicks.isEmpty())
        }
    }

    private class FirstObservedVeto(
        private val nestAtLowest: Boolean,
        private val cancelAt: EventPriority,
    ) : Listener {
        val requests = mutableListOf<PlayerGameModeChangeEvent>()
        private var firstObserved: PlayerGameModeChangeEvent? = null

        @EventHandler(priority = EventPriority.LOWEST)
        fun beforeShareControl(event: PlayerGameModeChangeEvent) {
            requests += event
            if (nestAtLowest && requests.size == 1) {
                event.player.gameMode = GameMode.SURVIVAL
            } else if (firstObserved == null) {
                firstObserved = event
                if (cancelAt == EventPriority.LOWEST) {
                    event.isCancelled = true
                }
            }
        }

        @EventHandler(priority = EventPriority.HIGH)
        fun veto(event: PlayerGameModeChangeEvent) {
            if (cancelAt == EventPriority.HIGH && event === firstObserved) {
                event.isCancelled = true
            }
        }

        val lateRetry =
            object : Listener {
                @EventHandler(priority = EventPriority.MONITOR)
                fun retry(event: PlayerGameModeChangeEvent) {
                    if (event === requests.first()) {
                        event.player.gameMode = GameMode.SURVIVAL
                    }
                }
            }
    }

    @Test
    fun restrictedFirstJoinKeepsTheWorldSurvivalException() {
        ModeFixture(
            GameMode.CREATIVE,
            deniedMode = PlayerMode.SURVIVAL,
            initialWorld = "restricted",
        ).runCase { fixture ->
            assertEquals(GameMode.SURVIVAL, fixture.actor.mode)
            assertTrue(fixture.state().ready)
            assertTrue(fixture.actor.kicks.isEmpty())
            assertFalse(fixture.hasScheduledTransition())
            val source = checkNotNull(fixture.records.saved).inactive.getValue(PlayerMode.CREATIVE)
            assertEquals(INITIAL_EXPERIENCE, source.totalExperience)
        }
    }

    @Test
    fun firstJoinSelectsTheFirstGrantedAlternativeOrRefusesEntry() {
        val denied = mutableSetOf(PlayerMode.CREATIVE)
        for (next in listOf(GameMode.SURVIVAL, GameMode.ADVENTURE, GameMode.SPECTATOR)) {
            ModeFixture(GameMode.CREATIVE, denied = denied).runCase { fixture ->
                assertEquals(next, fixture.actor.mode)
                assertFalse(fixture.state().pendingOrQuarantined)
                assertTrue(fixture.actor.kicks.isEmpty())
                val source = checkNotNull(fixture.records.saved).inactive.getValue(PlayerMode.CREATIVE)
                assertEquals(INITIAL_EXPERIENCE, source.totalExperience)
            }

            denied += next.playerMode()
        }

        ModeFixture(GameMode.CREATIVE, denied = denied).runCase { fixture ->
            assertEquals(1, fixture.actor.kicks.size)
            assertEquals(0, fixture.actor.inventoryWrites)
            assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
            assertTrue(fixture.state().pendingOrQuarantined)
        }
    }

    @Test
    fun vetoedSpectatorFallbackStillRefusesEntryWhenJournalCleanupForcesSpectator() {
        val denied = mutableSetOf(PlayerMode.CREATIVE, PlayerMode.SURVIVAL, PlayerMode.ADVENTURE)
        ModeFixture(GameMode.CREATIVE, denied = denied, joinImmediately = false).runCase { fixture ->
            val requests = mutableListOf<GameMode>()
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.MONITOR)
                    fun veto(event: PlayerGameModeChangeEvent) {
                        requests += event.newGameMode
                        if (requests.size == 1) {
                            event.isCancelled = true
                            fixture.records.failWrites = true
                        }
                    }
                },
            )
            fixture.actor.rejoin()

            assertEquals(listOf(GameMode.SPECTATOR, GameMode.SPECTATOR), requests)
            assertEquals(GameMode.SPECTATOR, fixture.actor.mode)
            assertTrue(fixture.records.quarantined)
            val journal = checkNotNull(fixture.records.saved?.transition)
            assertEquals(ProfileTransition.Phase.PREPARED, journal.phase)
            assertEquals(1, fixture.actor.kicks.size)
            assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
            assertEquals(0, fixture.actor.inventoryWrites)
        }
    }

    @Test
    fun vetoedFirstLoginFallbackRefusesEntryAfterDeathDuringDispatch() {
        verifyRefusalAfterDeath(failReconciliation = false)
    }

    @Test
    fun vetoedFirstLoginStillRefusesEntryWhenRespawnCannotClearTheJournal() {
        verifyRefusalAfterDeath(failReconciliation = true)
    }

    private fun verifyRefusalAfterDeath(failReconciliation: Boolean) {
        ModeFixture(GameMode.CREATIVE, deniedMode = PlayerMode.CREATIVE, joinImmediately = false).runCase { fixture ->
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.MONITOR)
                    fun veto(event: PlayerGameModeChangeEvent) {
                        if (event.newGameMode == GameMode.SURVIVAL) {
                            event.isCancelled = true
                            fixture.actor.dead = true
                        }
                    }
                },
            )
            fixture.actor.rejoin()

            val journal = checkNotNull(fixture.records.saved?.transition)
            assertEquals(ProfileTransition.Phase.PREPARED, journal.phase)
            assertTrue(fixture.actor.kicks.isEmpty())
            fixture.records.failWrites = failReconciliation
            fixture.actor.dead = false
            fixture.completeRespawn()

            assertEquals(1, fixture.actor.kicks.size)
            assertTrue(fixture.state().pendingOrQuarantined)
            assertEquals(failReconciliation, fixture.records.quarantined)
            assertEquals(if (failReconciliation) journal else null, fixture.records.saved?.transition)
            assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
            assertEquals(0, fixture.actor.inventoryWrites)
        }
    }

    @Test
    fun firstSpectatorWithResourcesIsQuarantinedBeforePermissionFallback() {
        ModeFixture(GameMode.SPECTATOR, deniedMode = PlayerMode.SPECTATOR).runCase { fixture ->
            val saved = checkNotNull(fixture.records.saved)
            assertTrue(fixture.records.quarantined)
            assertEquals(INITIAL_EXPERIENCE, saved.quarantine?.totalExperience)
            assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
            assertEquals(0, fixture.actor.inventoryWrites)
            assertTrue(fixture.actor.kicks.isEmpty())
            assertEquals(GameMode.SPECTATOR, fixture.actor.mode)
        }
    }

    @Test
    fun forcedLoginFollowsTheJournalAndRestoresTheSavedSurvivalProfile() {
        ModeFixture(GameMode.SURVIVAL, deniedMode = null).runCase { fixture ->
            assertTrue(fixture.actor.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            fixture.runNextTick()
            val adventure = fixture.records.saved

            fixture.actor.disconnect()
            assertFalse(fixture.actor.changeMode(GameMode.SURVIVAL, Cause.DEFAULT_GAMEMODE))
            assertEquals(adventure, fixture.records.saved)
            fixture.actor.rejoin()

            assertEquals(
                ProfileState.admitted(PlayerMode.SURVIVAL),
                fixture.state(),
            )
            assertEquals(INITIAL_LEVEL, fixture.actor.level)
            assertEquals(INITIAL_SLOT, fixture.actor.slot)
            assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
            assertNull(fixture.records.saved?.transition)
            assertFalse(fixture.records.quarantined)
            assertFalse(fixture.hasScheduledTransition())

            assertTrue(fixture.actor.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            fixture.runNextTick()
            assertEquals(0, fixture.actor.level)
            assertEquals(0, fixture.actor.experience)
            assertEquals(0, fixture.actor.slot)
        }
    }

    @Test
    fun rejectsForcedCreativeLoginWhenItsPermissionIsDenied() {
        ModeFixture(GameMode.ADVENTURE, deniedMode = PlayerMode.CREATIVE).runCase { fixture ->
            val saved = fixture.records.saved

            fixture.actor.disconnect()
            assertFalse(fixture.actor.changeMode(GameMode.CREATIVE, Cause.DEFAULT_GAMEMODE))
            fixture.actor.rejoin()

            assertEquals(
                ProfileState.admitted(PlayerMode.ADVENTURE),
                fixture.state(),
            )
            assertEquals(saved, fixture.records.saved)
            assertEquals(INITIAL_LEVEL, fixture.actor.level)
            assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
            assertFalse(fixture.records.quarantined)
        }
    }
}
