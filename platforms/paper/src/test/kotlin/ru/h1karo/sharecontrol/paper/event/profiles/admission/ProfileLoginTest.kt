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
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModeFixture.Companion.INITIAL_EXPERIENCE
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModeFixture.Companion.INITIAL_LEVEL
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModeFixture.Companion.INITIAL_SLOT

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
                        assertFalse(fixture.state().usableProfile)
                        fixture.denied += PlayerMode.CREATIVE
                    }
                },
            )
            fixture.rejoin()

            assertEquals(GameMode.SURVIVAL, fixture.mode)
            assertTrue(fixture.state().usableProfile)
            assertEquals(0, fixture.experience)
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
            assertEquals(0, fixture.experience)
            assertEquals(1, fixture.inventoryWrites)

            fixture.denied.clear()
            assertTrue(fixture.changeMode(GameMode.CREATIVE, Cause.COMMAND))
            fixture.runNextTick()
            assertEquals(INITIAL_LEVEL, fixture.level)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
            assertEquals(INITIAL_SLOT, fixture.slot)
        }
    }

    @Test
    fun choosesAdventureThenSpectatorAndNeverGrantsCreativeAsFallback() {
        val denied = mutableSetOf(PlayerMode.SURVIVAL)
        ModeFixture(GameMode.SURVIVAL, denied = denied).runCase { fixture ->
            assertEquals(GameMode.ADVENTURE, fixture.mode)
            fixture.disconnect()
            denied += PlayerMode.ADVENTURE
            fixture.rejoin()
            assertEquals(GameMode.SPECTATOR, fixture.mode)
            assertFalse(fixture.state().pendingOrQuarantined)

            fixture.disconnect()
            denied += PlayerMode.SPECTATOR
            fixture.rejoin()
            assertEquals(1, fixture.kicks.size)
            assertTrue(fixture.state().pendingOrQuarantined)
            assertFalse(fixture.records.quarantined)

            fixture.disconnect()
            denied -= PlayerMode.SURVIVAL
            fixture.rejoin()
            assertEquals(GameMode.SURVIVAL, fixture.mode)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
        }
    }

    @Test
    fun cancelledLoginFallbackKeepsTheDeniedSourceAndRefusesAdmission() {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
            fixture.disconnect()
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
            fixture.rejoin()

            assertEquals(original, fixture.records.saved)
            assertEquals(GameMode.CREATIVE, fixture.mode)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
            assertEquals(0, fixture.inventoryWrites)
            assertEquals(1, fixture.kicks.size)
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
            fixture.rejoin()

            assertEquals(listOf(GameMode.SURVIVAL), requests)
            assertEquals(1, fixture.kicks.size)
            assertTrue(fixture.state().pendingOrQuarantined)
            assertFalse(fixture.records.quarantined)
            assertEquals(PlayerMode.CREATIVE, fixture.records.saved?.activeMode)
            assertNull(fixture.records.saved?.transition)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
            assertEquals(0, fixture.inventoryWrites)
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
                            fixture.enterRestrictedWorld()
                        }
                    }
                },
            )
            fixture.rejoin()

            assertEquals(listOf(GameMode.ADVENTURE), requests)
            assertEquals(GameMode.ADVENTURE, fixture.mode)
            assertTrue(fixture.kicks.isEmpty())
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
            assertEquals(GameMode.ADVENTURE, fixture.mode)
            assertTrue(fixture.kicks.isEmpty())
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
            assertEquals(1, fixture.kicks.size)
            assertTrue(fixture.state().pendingOrQuarantined)
            assertEquals(PlayerMode.CREATIVE, fixture.records.saved?.activeMode)
            assertNull(fixture.records.saved?.transition)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
            assertEquals(0, fixture.inventoryWrites)
        }
    }

    @Test
    fun restrictedFirstJoinKeepsTheWorldSurvivalException() {
        ModeFixture(
            GameMode.CREATIVE,
            deniedMode = PlayerMode.SURVIVAL,
            initialWorld = "restricted",
        ).runCase { fixture ->
            assertEquals(GameMode.SURVIVAL, fixture.mode)
            assertTrue(fixture.state().usableProfile)
            assertTrue(fixture.kicks.isEmpty())
            val source = checkNotNull(fixture.records.saved).inactive.getValue(PlayerMode.CREATIVE)
            assertEquals(INITIAL_EXPERIENCE, source.totalExperience)
        }
    }

    @Test
    fun firstJoinSelectsTheFirstGrantedAlternativeOrRefusesEntry() {
        val denied = mutableSetOf(PlayerMode.CREATIVE)
        for (next in listOf(GameMode.SURVIVAL, GameMode.ADVENTURE, GameMode.SPECTATOR)) {
            ModeFixture(GameMode.CREATIVE, denied = denied).runCase { fixture ->
                assertEquals(next, fixture.mode)
                assertFalse(fixture.state().pendingOrQuarantined)
                assertTrue(fixture.kicks.isEmpty())
                val source = checkNotNull(fixture.records.saved).inactive.getValue(PlayerMode.CREATIVE)
                assertEquals(INITIAL_EXPERIENCE, source.totalExperience)
            }

            denied += next.playerMode()
        }

        ModeFixture(GameMode.CREATIVE, denied = denied).runCase { fixture ->
            assertEquals(1, fixture.kicks.size)
            assertEquals(0, fixture.inventoryWrites)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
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
            fixture.rejoin()

            assertEquals(GameMode.SPECTATOR, fixture.mode)
            assertTrue(fixture.records.quarantined)
            val journal = checkNotNull(fixture.records.saved?.transition)
            assertEquals(ProfileTransition.Phase.PREPARED, journal.phase)
            assertEquals(1, fixture.kicks.size)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
            assertEquals(0, fixture.inventoryWrites)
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
                            fixture.dead = true
                        }
                    }
                },
            )
            fixture.rejoin()

            val journal = checkNotNull(fixture.records.saved?.transition)
            assertEquals(ProfileTransition.Phase.PREPARED, journal.phase)
            assertTrue(fixture.kicks.isEmpty())
            fixture.records.failWrites = failReconciliation
            fixture.dead = false
            fixture.completeRespawn()

            assertEquals(1, fixture.kicks.size)
            assertTrue(fixture.state().pendingOrQuarantined)
            assertEquals(failReconciliation, fixture.records.quarantined)
            assertEquals(if (failReconciliation) journal else null, fixture.records.saved?.transition)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
            assertEquals(0, fixture.inventoryWrites)
        }
    }

    @Test
    fun firstSpectatorWithResourcesIsQuarantinedBeforePermissionFallback() {
        ModeFixture(GameMode.SPECTATOR, deniedMode = PlayerMode.SPECTATOR).runCase { fixture ->
            val saved = checkNotNull(fixture.records.saved)
            assertTrue(fixture.records.quarantined)
            assertEquals(INITIAL_EXPERIENCE, saved.quarantine?.totalExperience)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
            assertEquals(0, fixture.inventoryWrites)
            assertTrue(fixture.kicks.isEmpty())
            assertEquals(GameMode.SPECTATOR, fixture.mode)
        }
    }

    @Test
    fun forcedLoginFollowsTheJournalAndRestoresTheSavedSurvivalProfile() {
        ModeFixture(GameMode.SURVIVAL, deniedMode = null).runCase { fixture ->
            assertTrue(fixture.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            fixture.runNextTick()
            val adventure = fixture.records.saved

            fixture.disconnect()
            assertFalse(fixture.changeMode(GameMode.SURVIVAL, Cause.DEFAULT_GAMEMODE))
            assertEquals(adventure, fixture.records.saved)
            fixture.rejoin()

            assertEquals(
                ProfileState(PlayerMode.SURVIVAL, usableProfile = true, pendingOrQuarantined = false),
                fixture.state(),
            )
            assertEquals(INITIAL_LEVEL, fixture.level)
            assertEquals(INITIAL_SLOT, fixture.slot)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
            assertNull(fixture.records.saved?.transition)
            assertFalse(fixture.records.quarantined)
            assertFalse(fixture.hasScheduledTransition())

            assertTrue(fixture.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            fixture.runNextTick()
            assertEquals(0, fixture.level)
            assertEquals(0, fixture.experience)
            assertEquals(0, fixture.slot)
        }
    }

    @Test
    fun rejectsForcedCreativeLoginWhenItsPermissionIsDenied() {
        ModeFixture(GameMode.ADVENTURE, deniedMode = PlayerMode.CREATIVE).runCase { fixture ->
            val saved = fixture.records.saved

            fixture.disconnect()
            assertFalse(fixture.changeMode(GameMode.CREATIVE, Cause.DEFAULT_GAMEMODE))
            fixture.rejoin()

            assertEquals(
                ProfileState(PlayerMode.ADVENTURE, usableProfile = true, pendingOrQuarantined = false),
                fixture.state(),
            )
            assertEquals(saved, fixture.records.saved)
            assertEquals(INITIAL_LEVEL, fixture.level)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
            assertFalse(fixture.records.quarantined)
        }
    }
}
