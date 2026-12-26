// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import com.google.inject.AbstractModule
import com.google.inject.Guice
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.GameMode
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent.Cause
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerQuitEvent.QuitReason
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryView
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.plugin.EventExecutor
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.RegisteredListener
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.InventorySnapshot
import ru.h1karo.sharecontrol.core.profiles.PlayerProfiles
import ru.h1karo.sharecontrol.core.profiles.ProfilePermissions
import ru.h1karo.sharecontrol.core.profiles.ProfileRead
import ru.h1karo.sharecontrol.core.profiles.ProfileRecord
import ru.h1karo.sharecontrol.core.profiles.ProfileRules
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.profiles.ProfileWrite
import ru.h1karo.sharecontrol.core.profiles.TransitionPhase
import ru.h1karo.sharecontrol.messages.LocaleSettings
import ru.h1karo.sharecontrol.messages.MessageCatalogStore
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.MessagesModule
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.access.PermissionProvider
import ru.h1karo.sharecontrol.paper.access.PermissionRegistrar
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.config.WorldPolicyConfigReader
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.logging.Logger

internal class ProfileModeListenerTest {
    @Test
    fun waitsForJoinPermissionsBeforeExposingTheAssignedInventory() {
        ModeFixture(GameMode.CREATIVE, joinImmediately = false).use { fixture ->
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
        ModeFixture(GameMode.CREATIVE, deniedMode = PlayerMode.CREATIVE).use { fixture ->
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
        ModeFixture(GameMode.SURVIVAL, denied = denied).use { fixture ->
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
        ModeFixture(GameMode.CREATIVE).use { fixture ->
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
        ).use { fixture ->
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
        ).use { fixture ->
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
        ).use { fixture ->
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
        ).use { fixture ->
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
        ).use { fixture ->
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
            ModeFixture(GameMode.CREATIVE, denied = denied).use { fixture ->
                assertEquals(next, fixture.mode)
                assertFalse(fixture.state().pendingOrQuarantined)
                assertTrue(fixture.kicks.isEmpty())
                val source = checkNotNull(fixture.records.saved).inactive.getValue(PlayerMode.CREATIVE)
                assertEquals(INITIAL_EXPERIENCE, source.totalExperience)
            }

            denied += next.profileMode()
        }

        ModeFixture(GameMode.CREATIVE, denied = denied).use { fixture ->
            assertEquals(1, fixture.kicks.size)
            assertEquals(0, fixture.inventoryWrites)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
            assertTrue(fixture.state().pendingOrQuarantined)
        }
    }

    @Test
    fun vetoedLiveFallbackStillRefusesEntryWhenJournalCleanupForcesSpectator() {
        ModeFixture(GameMode.CREATIVE, deniedMode = PlayerMode.CREATIVE, joinImmediately = false).use { fixture ->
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
            assertEquals(TransitionPhase.PREPARED, journal.phase)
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
        ModeFixture(GameMode.CREATIVE, deniedMode = PlayerMode.CREATIVE, joinImmediately = false).use { fixture ->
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
            assertEquals(TransitionPhase.PREPARED, journal.phase)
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
        ModeFixture(GameMode.SPECTATOR, deniedMode = PlayerMode.SPECTATOR).use { fixture ->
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
        ModeFixture(GameMode.SURVIVAL, deniedMode = null).use { fixture ->
            assertTrue(fixture.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            fixture.runNextTick()
            val adventure = fixture.records.saved

            fixture.disconnect()
            assertFalse(fixture.changeMode(GameMode.SURVIVAL, Cause.DEFAULT_GAMEMODE))
            assertEquals(adventure, fixture.records.saved)
            fixture.rejoin()

            assertEquals(ProfileState(PlayerMode.SURVIVAL, true, false), fixture.state())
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
        ModeFixture(GameMode.ADVENTURE, deniedMode = PlayerMode.CREATIVE).use { fixture ->
            val saved = fixture.records.saved

            fixture.disconnect()
            assertFalse(fixture.changeMode(GameMode.CREATIVE, Cause.DEFAULT_GAMEMODE))
            fixture.rejoin()

            assertEquals(ProfileState(PlayerMode.ADVENTURE, true, false), fixture.state())
            assertEquals(saved, fixture.records.saved)
            assertEquals(INITIAL_LEVEL, fixture.level)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
            assertFalse(fixture.records.quarantined)
        }
    }

    @Test
    fun deliversModeDenialInThePlayersLocale() {
        ModeFixture(GameMode.SURVIVAL, deniedMode = PlayerMode.CREATIVE).use { fixture ->
            fixture.locale = "ru"

            assertFalse(fixture.changeMode(GameMode.CREATIVE, Cause.COMMAND))

            val reply = LegacyComponentSerializer.legacySection().serialize(fixture.replies.single())
            assertEquals("[ShareControl] У вас нет доступа к этому режиму игры здесь.", reply)
        }
    }

    @Test
    fun clearsAnAlreadyUsedItemWhenATransitionBecomesPending() {
        ModeFixture(GameMode.SURVIVAL).use { fixture ->
            fixture.activeItem = true

            assertTrue(fixture.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            assertTrue(fixture.state().pendingOrQuarantined)
            assertFalse(fixture.activeItem)

            fixture.runNextTick()
            assertEquals(ProfileState(PlayerMode.ADVENTURE, true, false), fixture.state())
        }
    }

    @Test
    fun recordsTheSourceOnlyAfterSynchronousInventoryUseCompletes() {
        ModeFixture(GameMode.SURVIVAL).use { fixture ->
            val saved = fixture.records.saved
            fixture.inventoryUses.beginPlacement(fixture.player)

            assertFalse(fixture.changeMode(GameMode.ADVENTURE, Cause.PLUGIN))
            assertEquals(saved, fixture.records.saved)
            assertEquals(ProfileState(PlayerMode.SURVIVAL, true, false), fixture.state())
            assertFalse(fixture.hasScheduledTransition())

            assertTrue(fixture.inventoryUses.placementConflicted(fixture.player))
            fixture.inventoryUses.beginPlacement(fixture.player)
            assertFalse(fixture.inventoryUses.placementConflicted(fixture.player))
            fixture.inventoryUses.clear()
            assertTrue(fixture.changeMode(GameMode.ADVENTURE, Cause.PLUGIN))
            fixture.runNextTick()
            assertEquals(ProfileState(PlayerMode.ADVENTURE, true, false), fixture.state())
        }
    }

    @Test
    fun keepsForcedLoginPendingWhenThePlayerDiesBeforeItSettles() {
        ModeFixture(GameMode.SURVIVAL).use { fixture ->
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.MONITOR)
                    fun dieDuringReplay(event: PlayerGameModeChangeEvent) {
                        if (event.cause == Cause.PLUGIN && event.newGameMode == GameMode.ADVENTURE) {
                            fixture.dead = true
                        }
                    }
                },
            )

            fixture.disconnect()
            assertFalse(fixture.changeMode(GameMode.ADVENTURE, Cause.DEFAULT_GAMEMODE))
            fixture.rejoin()

            assertEquals(GameMode.ADVENTURE, fixture.mode)
            assertTrue(fixture.state().pendingOrQuarantined)
            val journal = requireNotNull(fixture.records.saved?.transition)
            assertEquals(TransitionPhase.PREPARED, journal.phase)

            fixture.dead = false
            fixture.profiles.finish(fixture.player)
            assertEquals(ProfileState(PlayerMode.ADVENTURE, true, false), fixture.state())
            assertNull(fixture.records.saved?.transition)
        }
    }

    @Test
    fun doesNotReplayAForcedLoginAssignmentCancelledByAnotherPlugin() {
        ModeFixture(GameMode.ADVENTURE).use { fixture ->
            val saved = fixture.records.saved
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.HIGHEST)
                    fun veto(event: PlayerGameModeChangeEvent) {
                        if (event.cause == Cause.DEFAULT_GAMEMODE) {
                            event.isCancelled = true
                        }
                    }
                },
            )

            fixture.disconnect()
            assertFalse(fixture.changeMode(GameMode.SURVIVAL, Cause.DEFAULT_GAMEMODE))
            fixture.rejoin()

            assertEquals(ProfileState(PlayerMode.ADVENTURE, true, false), fixture.state())
            assertEquals(saved, fixture.records.saved)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
        }
    }

    @Test
    fun retainsAppliedJournalWhenTheSourceSnapshotCannotBeRestored() {
        ModeFixture(GameMode.CREATIVE).use { fixture ->
            val target =
                emptySnapshot().copy(
                    selectedSlot = INITIAL_SLOT,
                    level = INITIAL_LEVEL,
                    totalExperience = INITIAL_EXPERIENCE,
                )
            // Model a source the live adapter cannot decode without initializing Paper's item registry.
            val source = InventorySnapshot.empty(INVENTORY_SIZE + 1)
            val record = ProfileRules.bootstrap(PlayerMode.SURVIVAL, emptySnapshot(), emptyList())
            val seeded = record.copy(inactive = record.inactive + (PlayerMode.CREATIVE to target))
            val prepared = checkNotNull(ProfileRules.prepare(seeded, PlayerMode.CREATIVE, source, target))
            val applied = checkNotNull(prepared.transition).copy(phase = TransitionPhase.APPLIED)
            val journal = prepared.copy(transition = applied)

            fixture.disconnect()
            fixture.records.write(fixture.player.uniqueId, journal)
            fixture.rejoin()

            assertEquals(journal, fixture.records.saved)
            assertTrue(fixture.records.quarantined)
            assertEquals(ProfileState(PlayerMode.SPECTATOR, false, true), fixture.state())
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
            assertEquals(0, fixture.inventoryWrites)
        }
    }

    @Test
    fun lateNeighborCancellationRestoresTheRecordAndLeavesTheLiveProfileUntouched() {
        ModeFixture(GameMode.SURVIVAL).use { fixture ->
            val original = fixture.records.saved
            val neighbor =
                object : Listener {
                    @EventHandler(priority = EventPriority.MONITOR)
                    fun veto(event: PlayerGameModeChangeEvent) {
                        event.isCancelled = true
                    }
                }
            fixture.events.register(neighbor)

            assertFalse(fixture.changeMode(GameMode.CREATIVE, Cause.COMMAND))
            assertNotNull(fixture.records.saved?.transition)
            fixture.runNextTick()

            assertEquals(GameMode.SURVIVAL, fixture.mode)
            assertEquals(original, fixture.records.saved)
            assertEquals(INITIAL_LEVEL, fixture.level)
            assertEquals(INITIAL_SLOT, fixture.slot)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
            assertEquals(0, fixture.inventoryWrites)
            assertFalse(fixture.profiles.state(fixture.player.uniqueId).pendingOrQuarantined)
        }
    }

    @Test
    fun delaysWorldFallbackWhileProtectedRespawnIsRestoringExperience() {
        ModeFixture(GameMode.CREATIVE).use { fixture ->
            val saved = fixture.records.saved
            fixture.protectedDeath = true

            fixture.enterRestrictedWorld()
            assertFalse(fixture.changeMode(GameMode.ADVENTURE, Cause.PLUGIN))

            assertEquals(GameMode.CREATIVE, fixture.mode)
            assertEquals(saved, fixture.records.saved)
            assertFalse(fixture.state().usableProfile)
            assertFalse(fixture.hasScheduledTransition())

            fixture.protectedDeath = false
            fixture.completeRespawn()
            fixture.runNextTick()
            assertEquals(ProfileState(PlayerMode.SURVIVAL, true, false), fixture.state())
            val creative = requireNotNull(fixture.records.saved).inactive.getValue(PlayerMode.CREATIVE)
            assertEquals(INITIAL_EXPERIENCE, creative.totalExperience)
        }
    }

    @Test
    fun replaysForcedLoginOnlyAfterAnOrdinaryDeathResetsExperience() {
        ModeFixture(GameMode.SURVIVAL).use { fixture ->
            val saved = fixture.records.saved
            fixture.dead = true
            fixture.disconnect()
            assertFalse(fixture.changeMode(GameMode.ADVENTURE, Cause.DEFAULT_GAMEMODE))
            fixture.rejoin()

            assertEquals(GameMode.SURVIVAL, fixture.mode)
            assertEquals(saved, fixture.records.saved)
            fixture.resetOnRespawn()
            assertFalse(fixture.changeMode(GameMode.ADVENTURE, Cause.PLUGIN))
            assertEquals(saved, fixture.records.saved)
            fixture.completeRespawn()

            assertEquals(ProfileState(PlayerMode.ADVENTURE, true, false), fixture.state())
            val survival = requireNotNull(fixture.records.saved).inactive.getValue(PlayerMode.SURVIVAL)
            assertEquals(0, survival.totalExperience)
            assertNull(fixture.records.saved?.transition)
            assertFalse(fixture.records.quarantined)
        }
    }

    @Test
    fun recoversTheExperienceOfAnAliveLoginSavedBeforePostRespawn() {
        ModeFixture(GameMode.SURVIVAL).use { fixture ->
            fixture.disconnect()
            fixture.resetOnRespawn()
            fixture.protectedDeath = true
            assertFalse(fixture.changeMode(GameMode.ADVENTURE, Cause.DEFAULT_GAMEMODE))
            fixture.rejoin()

            assertEquals(ProfileState(PlayerMode.ADVENTURE, true, false), fixture.state())
            val survival = requireNotNull(fixture.records.saved).inactive.getValue(PlayerMode.SURVIVAL)
            assertEquals(INITIAL_LEVEL, survival.level)
            assertEquals(INITIAL_EXPERIENCE, survival.totalExperience)
            assertEquals(0.375f, survival.progress)
            assertFalse(fixture.protectedDeath)
            assertFalse(fixture.records.quarantined)
        }
    }

    @Test
    fun preservesCorruptProtectedDeathExperienceInQuarantine() {
        ModeFixture(GameMode.SURVIVAL).use { fixture ->
            val saved = fixture.records.saved
            fixture.disconnect()
            fixture.protectedDeath = true
            fixture.protectedExperience = intArrayOf(INITIAL_LEVEL, Float.NaN.toRawBits(), INITIAL_EXPERIENCE)
            fixture.rejoin()

            assertEquals(saved, fixture.records.saved)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
            assertTrue(fixture.protectedDeath)
            assertTrue(fixture.records.quarantined)
            assertEquals(ProfileState(PlayerMode.SPECTATOR, false, true), fixture.state())
        }
    }

    @Test
    fun worldFallbackUsesRegularProfileTransitionWithoutTheSurvivalGrant() {
        ModeFixture(GameMode.CREATIVE, deniedMode = PlayerMode.SURVIVAL).use { fixture ->
            assertFalse(fixture.changeMode(GameMode.SURVIVAL, Cause.COMMAND))
            assertEquals(GameMode.CREATIVE, fixture.mode)
            assertEquals(1, fixture.records.writes)

            fixture.enterRestrictedWorld()
            assertEquals(GameMode.SURVIVAL, fixture.mode)
            assertTrue(fixture.profiles.state(fixture.player.uniqueId).pendingOrQuarantined)
            fixture.runNextTick()

            val completed = checkNotNull(fixture.records.saved)
            assertEquals(PlayerMode.SURVIVAL, completed.activeMode)
            assertNull(completed.transition)
            val creative = completed.inactive.getValue(PlayerMode.CREATIVE)
            assertEquals(INITIAL_LEVEL, creative.level)
            assertEquals(INITIAL_SLOT, creative.selectedSlot)
            assertEquals(INITIAL_EXPERIENCE, creative.totalExperience)
            assertEquals(0, fixture.level)
            assertEquals(0, fixture.slot)
            assertEquals(0, fixture.experience)
            assertEquals(1, fixture.inventoryWrites)
            assertTrue(fixture.profiles.state(fixture.player.uniqueId).usableProfile)
        }
    }

    @Test
    fun refusesCreativeInARestrictedWorldBeforeWritingTheJournal() {
        ModeFixture(GameMode.SURVIVAL).use { fixture ->
            val original = fixture.records.saved
            fixture.enterRestrictedWorld()

            assertFalse(fixture.changeMode(GameMode.CREATIVE, Cause.COMMAND))
            assertEquals(GameMode.SURVIVAL, fixture.mode)
            assertEquals(original, fixture.records.saved)
            assertEquals(1, fixture.records.writes)
            assertEquals(0, fixture.inventoryWrites)
        }
    }

    @Test
    fun enforcesRestrictedWorldAfterCancelledTransitionSettles() {
        ModeFixture(GameMode.CREATIVE).use { fixture ->
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.MONITOR)
                    fun veto(event: PlayerGameModeChangeEvent) {
                        if (event.newGameMode == GameMode.ADVENTURE) {
                            fixture.enterRestrictedWorld()
                            event.isCancelled = true
                        }
                    }
                },
            )

            assertFalse(fixture.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            assertEquals(GameMode.CREATIVE, fixture.mode)
            val pending = checkNotNull(fixture.records.saved?.transition)
            assertEquals(PlayerMode.ADVENTURE, pending.target)
            fixture.runNextTick()
            assertEquals(GameMode.SURVIVAL, fixture.mode)
            fixture.runNextTick()

            val completed = checkNotNull(fixture.records.saved)
            assertNull(completed.transition)
            assertEquals(INITIAL_LEVEL, completed.inactive.getValue(PlayerMode.CREATIVE).level)
            assertEquals(ProfileState(PlayerMode.SURVIVAL, true, false), fixture.state())
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun cancelledWorldFallbackSettlesWithoutSchedulingAnotherFallback() {
        ModeFixture(GameMode.CREATIVE).use { fixture ->
            val original = fixture.records.saved
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.MONITOR)
                    fun veto(event: PlayerGameModeChangeEvent) {
                        if (event.cause == Cause.PLUGIN && event.newGameMode == GameMode.SURVIVAL) {
                            event.isCancelled = true
                        }
                    }
                },
            )

            fixture.enterRestrictedWorld()
            val pending = checkNotNull(fixture.records.saved?.transition)
            assertEquals(PlayerMode.SURVIVAL, pending.target)
            fixture.runNextTick()

            assertEquals(GameMode.CREATIVE, fixture.mode)
            assertEquals(original, fixture.records.saved)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun retainsPreparedJournalWhenEffectsRemainAfterRemoval() {
        ModeFixture(GameMode.SURVIVAL).use { fixture ->
            fixture.reportEffectsAfterRemoval = true
            assertTrue(fixture.changeMode(GameMode.CREATIVE, Cause.COMMAND))
            val prepared = checkNotNull(fixture.records.saved)
            val pending = checkNotNull(prepared.transition)
            assertEquals(TransitionPhase.PREPARED, pending.phase)
            assertEquals(INITIAL_LEVEL, pending.sourceSnapshot.level)
            fixture.runNextTick()

            assertEquals(prepared, fixture.records.saved)
            assertEquals(ProfileState(PlayerMode.SPECTATOR, false, true), fixture.state())
            assertTrue(fixture.records.quarantined)
        }
    }

    private companion object {
        const val INITIAL_LEVEL = 7
        const val INITIAL_SLOT = 3
        const val INITIAL_EXPERIENCE = 91
        const val INVENTORY_SIZE = 41

        fun emptySnapshot(): InventorySnapshot = InventorySnapshot.empty(INVENTORY_SIZE)
    }

    private class ModeFixture(
        initialMode: GameMode,
        deniedMode: PlayerMode? = null,
        val denied: MutableSet<PlayerMode> = mutableSetOf<PlayerMode>().apply { deniedMode?.let(::add) },
        initialWorld: String = "ordinary",
        joinImmediately: Boolean = true,
    ) : AutoCloseable {
        val records = MemoryProfiles()
        val events = TestProfileEvents()
        val replies = mutableListOf<Component>()
        val kicks = mutableListOf<Component>()
        var locale = "en"
        private val logger = Logger.getAnonymousLogger()
        private val playerId: UUID = UUID.randomUUID()
        val profiles = ProfileCoordinator(records, logger)
        val inventoryUses = ProfileInventoryUses()
        private val queue = ArrayDeque<() -> Unit>()
        private var online = true
        var mode = initialMode
            private set
        var level = INITIAL_LEVEL
            private set
        var slot = INITIAL_SLOT
            private set
        var inventoryWrites = 0
            private set
        private var items = arrayOfNulls<ItemStack>(INVENTORY_SIZE)
        private var progress = 0f
        var experience = INITIAL_EXPERIENCE
            private set
        private var world = world(initialWorld)
        var activeItem = false
        var dead = false
        var protectedDeath = false
        var protectedExperience = intArrayOf(INITIAL_LEVEL, 0.375f.toRawBits(), INITIAL_EXPERIENCE)
        private val data =
            proxy(PersistentDataContainer::class.java) { method, _ ->
                when (method) {
                    "has" -> protectedDeath
                    "get" -> protectedExperience
                    "remove" -> protectedDeath = false
                    else -> error("Unexpected PDC call: $method")
                }
            }
        var reportEffectsAfterRemoval = false
        private var effectReads = 0
        private val inventory =
            proxy(PlayerInventory::class.java) { method, args ->
                when (method) {
                    "getSize" -> items.size
                    "getContents" -> items.copyOf()
                    "setContents" -> replaceInventory(args.single())
                    "getHeldItemSlot" -> slot
                    "setHeldItemSlot" -> slot = args.single() as Int
                    else -> error("Unexpected inventory call: $method")
                }
            }
        private val emptyTop =
            proxy(Inventory::class.java) { method, _ ->
                check(method == "getContents") { "Unexpected top inventory call: $method" }
                emptyArray<ItemStack>()
            }
        private val view =
            proxy(InventoryView::class.java) { method, _ ->
                when (method) {
                    "getCursor" -> null
                    "getTopInventory" -> emptyTop
                    else -> error("Unexpected inventory view call: $method")
                }
            }
        val player: Player =
            proxy(Player::class.java) { method, args ->
                when (method) {
                    "getUniqueId" -> playerId
                    "getPersistentDataContainer" -> data
                    "isOnline" -> online
                    "getGameMode" -> mode
                    "setGameMode" -> changeMode(args.single() as GameMode, Cause.PLUGIN)
                    "getWorld" -> world
                    "getInventory" -> inventory
                    "getOpenInventory" -> view
                    "getLevel" -> level
                    "setLevel" -> level = args.single() as Int
                    "getExp" -> progress
                    "setExp" -> progress = args.single() as Float
                    "getTotalExperience" -> experience
                    "setTotalExperience" -> experience = args.single() as Int
                    "getActivePotionEffects" -> readEffects()
                    "kick" -> kicks.add(args.first() as Component)
                    "getLocale" -> locale
                    "closeInventory" -> Unit
                    "sendMessage" -> replies.add(args.single() as Component)
                    "clearActiveItem" -> activeItem = false
                    "isDead" -> dead
                    else -> error("Unexpected player call: $method")
                }
            }

        private val modes: ProfileModeListener

        init {
            val settings =
                object : PluginSettings {
                    override val current =
                        WorldPolicyConfigReader().read(
                            """
                            config-version: 1
                            defaults:
                              creative-admission: true
                            worlds:
                              restricted:
                                creative-admission: false
                            """.trimIndent(),
                        )
                }
            val access =
                PaperAccess(
                    PermissionProvider { _, node -> denied.none { ProfilePermissions.forMode(it).node == node } },
                    object : PermissionRegistrar {
                        override fun register(action: ActionPermission) = Unit

                        override fun unregister(permissionNode: String) = Unit
                    },
                )
            PlayerMode.entries.map(ProfilePermissions::forMode).forEach(access::register)

            modes =
                ProfileModeListener(profiles, settings, access, messages(), logger, inventoryUses) { _, task ->
                    queue.addLast(task)
                }
            events.register(modes)
            if (joinImmediately) {
                rejoin()
            }
        }

        fun changeMode(
            requested: GameMode,
            cause: Cause,
        ): Boolean {
            val event = PlayerGameModeChangeEvent(player, requested, cause, null)
            events.dispatch(event)
            if (!event.isCancelled) {
                mode = requested
            }

            return !event.isCancelled
        }

        fun enterRestrictedWorld() {
            val from = world
            world = world("restricted")
            events.dispatch(PlayerChangedWorldEvent(player, from))
        }

        fun runNextTick() {
            queue.removeFirst().invoke()
        }

        fun resetOnRespawn() {
            profiles.beginRespawn(player)
            dead = false
            level = 0
            experience = 0
        }

        fun completeRespawn() {
            profiles.completeRespawn(player)
            modes.onRespawnReady(player)
        }

        fun disconnect() {
            events.dispatch(PlayerQuitEvent(player, Component.empty(), QuitReason.DISCONNECTED))
            online = false
        }

        fun rejoin() {
            online = true
            events.dispatch(PlayerJoinEvent(player, Component.empty()))
        }

        fun hasScheduledTransition(): Boolean = queue.isNotEmpty()

        fun state(): ProfileState = profiles.state(playerId)

        override fun close() {
            events.close()
        }

        // A server test exercises the actual removal veto. This fixture models the effect check after removal
        // without initializing Paper's potion registry. The remaining effect is only checked for presence.
        private fun readEffects(): List<Any> {
            effectReads++
            return if (reportEffectsAfterRemoval && effectReads > 1) listOf(Any()) else emptyList()
        }

        @Suppress("UNCHECKED_CAST")
        private fun replaceInventory(contents: Any?) {
            items = (contents as Array<ItemStack?>).copyOf()
            inventoryWrites++
        }

        private fun world(name: String): World {
            val id = UUID.randomUUID()
            return proxy(World::class.java) { method, _ ->
                when (method) {
                    "getUID" -> id
                    "getName" -> name
                    else -> error("Unexpected world call: $method")
                }
            }
        }

        private fun messages(): MessageService {
            val injector =
                Guice.createInjector(
                    MessagesModule(),
                    object : AbstractModule() {
                        override fun configure() {
                            Multibinder
                                .newSetBinder(binder(), MessageDomain::class.java)
                                .addBinding()
                                .toInstance(ProfileMessages.domain)
                        }

                        @Provides
                        @Singleton
                        fun snapshots(store: MessageCatalogStore): MessageSnapshotProvider {
                            val snapshot = store.loadPackaged(LocaleSettings())
                            return MessageSnapshotProvider { snapshot }
                        }
                    },
                )
            return injector.getInstance(MessageService::class.java)
        }
    }

    private class MemoryProfiles : PlayerProfiles {
        var failWrites = false
        var saved: ProfileRecord? = null
            private set
        var writes = 0
            private set
        var quarantined = false
            private set

        override fun read(playerId: UUID): ProfileRead =
            if (quarantined) ProfileRead.Quarantined else saved?.let { ProfileRead.Valid(it) } ?: ProfileRead.Missing

        override fun write(
            playerId: UUID,
            record: ProfileRecord,
        ): ProfileWrite {
            if (failWrites) {
                return ProfileWrite.UNAVAILABLE
            }

            saved = record
            writes++
            return ProfileWrite.WRITTEN
        }

        override fun quarantine(playerId: UUID): ProfileWrite {
            quarantined = true
            return ProfileWrite.WRITTEN
        }
    }
}

internal class TestProfileEvents : AutoCloseable {
    private val plugin = proxy(Plugin::class.java) { method, _ -> error("Unexpected plugin call: $method") }
    private val listeners = mutableListOf<Listener>()

    fun register(listener: Listener) {
        listeners += listener
        for (method in listener.javaClass.methods) {
            val handler = method.getAnnotation(EventHandler::class.java) ?: continue
            val eventType = method.parameterTypes.single().asSubclass(Event::class.java)
            val handlers = eventType.getMethod("getHandlerList").invoke(null) as HandlerList
            handlers.register(
                RegisteredListener(
                    listener,
                    EventExecutor.create(method, eventType),
                    handler.priority,
                    plugin,
                    handler.ignoreCancelled,
                ),
            )
        }
    }

    fun dispatch(event: Event) {
        for (registration in event.handlers.registeredListeners) {
            if (registration.plugin === plugin) {
                registration.callEvent(event)
            }
        }
    }

    override fun close() {
        listeners.forEach(HandlerList::unregisterAll)
    }
}

private fun <T> proxy(
    type: Class<T>,
    call: (String, Array<out Any?>) -> Any?,
): T =
    type.cast(
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { instance, method, args ->
            when (method.name) {
                "hashCode" -> System.identityHashCode(instance)
                "equals" -> instance === args?.single()
                else -> call(method.name, args ?: emptyArray())
            }
        },
    )
