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
    fun vetoedLiveFallbackStillRefusesEntryWhenJournalCleanupForcesSpectator() {
        ModeFixture(GameMode.CREATIVE, deniedMode = PlayerMode.CREATIVE, joinImmediately = false).runCase { fixture ->
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.MONITOR)
                    fun veto(event: PlayerGameModeChangeEvent) {
                        if (event.newGameMode == GameMode.SURVIVAL) {
                            event.isCancelled = true
                            fixture.records.failWrites = true
                        }
                    }
                },
            )
            fixture.actor.rejoin()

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
