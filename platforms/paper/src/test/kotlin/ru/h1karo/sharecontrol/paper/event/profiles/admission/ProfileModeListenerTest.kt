// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.GameMode
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent.Cause
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.ProfileRules
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.profiles.ProfileTransition
import ru.h1karo.sharecontrol.core.profiles.inventory.InventorySnapshot
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModeFixture.Companion.INITIAL_EXPERIENCE
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModeFixture.Companion.INITIAL_LEVEL
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModeFixture.Companion.INITIAL_SLOT
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModeFixture.Companion.INVENTORY_SIZE
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModeFixture.Companion.emptySnapshot
import java.util.logging.Filter
import java.util.logging.Handler
import java.util.logging.LogRecord

internal class ProfileModeListenerTest {
    @Test
    fun failedScenarioReleasesModeHandlers() {
        val handlers = PlayerGameModeChangeEvent.getHandlerList()
        val before = handlers.registeredListeners.toList()
        val interruption = IllegalStateException("Interrupted scenario")
        val failure =
            assertThrows(IllegalStateException::class.java) {
                ModeFixture(GameMode.SURVIVAL).runCase {
                    assertTrue(handlers.registeredListeners.size > before.size)
                    throw interruption
                }
            }

        assertSame(interruption, failure)
        assertEquals(before, handlers.registeredListeners.toList())
    }

    @Test
    fun deliversModeDenialInThePlayersLocale() {
        ModeFixture(GameMode.SURVIVAL, deniedMode = PlayerMode.CREATIVE).runCase { fixture ->
            fixture.locale = "ru"

            assertFalse(fixture.changeMode(GameMode.CREATIVE, Cause.COMMAND))

            val reply = LegacyComponentSerializer.legacySection().serialize(fixture.replies.single())
            assertEquals("[ShareControl] У вас нет доступа к этому режиму игры здесь.", reply)
        }
    }

    @Test
    fun clearsAnAlreadyUsedItemWhenATransitionBecomesPending() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            fixture.activeItem = true

            assertTrue(fixture.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            assertTrue(fixture.state().pendingOrQuarantined)
            assertFalse(fixture.activeItem)

            fixture.runNextTick()
            assertEquals(
                ProfileState(PlayerMode.ADVENTURE, usableProfile = true, pendingOrQuarantined = false),
                fixture.state(),
            )
        }
    }

    @Test
    fun staleQuitAndRespawnCannotConsumeTheReplacementLoginMode() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            val previous = fixture.player
            fixture.disconnect()
            assertFalse(fixture.changeMode(GameMode.CREATIVE, Cause.DEFAULT_GAMEMODE))
            fixture.replacePlayer()
            assertEquals(previous, fixture.player)
            assertFalse(fixture.changeMode(GameMode.ADVENTURE, Cause.DEFAULT_GAMEMODE))
            fixture.staleCallbacks(previous)
            fixture.rejoin()

            assertEquals(GameMode.ADVENTURE, fixture.mode)
            assertEquals(1, fixture.inventoryWrites)
            assertFalse(fixture.records.quarantined)
        }
    }

    @Test
    fun missingTargetLeavesTheLiveInventoryAndSavedRecordForRecovery() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            val saved = checkNotNull(fixture.records.saved)
            val incomplete = saved.copy(inactive = saved.inactive - PlayerMode.ADVENTURE)
            fixture.records.write(fixture.player.uniqueId, incomplete)

            assertFalse(fixture.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            assertTrue(fixture.records.quarantined)
            assertEquals(incomplete, fixture.records.saved)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
            assertEquals(0, fixture.inventoryWrites)
        }
    }

    @Test
    fun failedCheckpointStillVetoesReopenedRequestWhenLoggingFails() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            fixture.logger.filter = Filter { error("Broken handler") }
            fixture.records.failWrites = true
            reopenAdventure(fixture)

            assertFalse(fixture.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            assertTrue(fixture.records.quarantined)
            assertEquals(GameMode.SPECTATOR, fixture.mode)
            assertNull(fixture.records.saved?.transition)
        }
    }

    @Test
    fun failedQuarantineStillVetoesReopenedRequestAndBlocksActions() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            fixture.records.failWrites = true
            fixture.records.failQuarantine = true
            reopenAdventure(fixture)

            assertFalse(fixture.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            assertEquals(GameMode.SURVIVAL, fixture.mode)
            assertTrue(fixture.state().pendingOrQuarantined)
            assertFalse(fixture.state().usableProfile)
            assertNull(fixture.records.saved?.transition)
        }
    }

    private fun reopenAdventure(fixture: ModeFixture) {
        fixture.events.register(
            object : Listener {
                @EventHandler(priority = EventPriority.LOWEST)
                fun veto(event: PlayerGameModeChangeEvent) {
                    if (event.newGameMode == GameMode.ADVENTURE) {
                        event.isCancelled = true
                    }
                }

                @EventHandler(priority = EventPriority.HIGHEST)
                fun reopen(event: PlayerGameModeChangeEvent) {
                    if (event.newGameMode == GameMode.ADVENTURE) {
                        event.isCancelled = false
                    }
                }
            },
        )
    }

    @Test
    fun reopenedRequestStartsOneTransitionAtMonitor() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            val before = fixture.records.writes
            reopenAdventure(fixture)

            assertTrue(fixture.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            assertEquals(before + 1, fixture.records.writes)
            val pending = checkNotNull(fixture.records.saved?.transition)
            assertEquals(ProfileTransition.Phase.PREPARED, pending.phase)
            fixture.runNextTick()

            assertEquals(PlayerMode.ADVENTURE, fixture.records.saved?.activeMode)
            assertNull(fixture.records.saved?.transition)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun reopenedDenialReportsOnceAndLeavesTheRecordUsable() {
        ModeFixture(GameMode.SURVIVAL, deniedMode = PlayerMode.CREATIVE).runCase { fixture ->
            val before = fixture.records.writes
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.HIGHEST)
                    fun reopen(event: PlayerGameModeChangeEvent) {
                        event.isCancelled = false
                    }
                },
            )

            assertFalse(fixture.changeMode(GameMode.CREATIVE, Cause.COMMAND))
            assertEquals(1, fixture.replies.size)
            assertEquals(before, fixture.records.writes)
            assertTrue(fixture.state().usableProfile)
            assertFalse(fixture.records.quarantined)
        }
    }

    @Test
    fun quitSettlesOnceBeforeTheDelayedCompletion() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            assertTrue(fixture.changeMode(GameMode.ADVENTURE, Cause.PLUGIN))
            fixture.disconnect()

            val settled = checkNotNull(fixture.records.saved)
            assertNull(settled.transition)
            assertEquals(PlayerMode.ADVENTURE, settled.activeMode)
            val writes = fixture.records.writes
            fixture.runNextTick()
            fixture.rejoin()
            fixture.profiles.finish(fixture.player)

            assertEquals(writes, fixture.records.writes)
            assertEquals(settled, fixture.records.saved)
            assertFalse(fixture.records.quarantined)
        }
    }

    @Test
    fun recordsTheSourceOnlyAfterSynchronousInventoryUseCompletes() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            val saved = fixture.records.saved
            fixture.inventoryUses.beginPlacement(fixture.player)

            assertFalse(fixture.changeMode(GameMode.ADVENTURE, Cause.PLUGIN))
            assertEquals(saved, fixture.records.saved)
            assertEquals(
                ProfileState(PlayerMode.SURVIVAL, usableProfile = true, pendingOrQuarantined = false),
                fixture.state(),
            )
            assertFalse(fixture.hasScheduledTransition())

            assertTrue(fixture.inventoryUses.placementConflicted(fixture.player))
            fixture.inventoryUses.beginPlacement(fixture.player)
            assertFalse(fixture.inventoryUses.placementConflicted(fixture.player))
            fixture.inventoryUses.clear()
            assertTrue(fixture.changeMode(GameMode.ADVENTURE, Cause.PLUGIN))
            fixture.runNextTick()
            assertEquals(
                ProfileState(PlayerMode.ADVENTURE, usableProfile = true, pendingOrQuarantined = false),
                fixture.state(),
            )
        }
    }

    @Test
    fun keepsForcedLoginPendingWhenThePlayerDiesBeforeItSettles() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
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
            assertEquals(ProfileTransition.Phase.PREPARED, journal.phase)

            fixture.dead = false
            fixture.profiles.finish(fixture.player)
            assertEquals(
                ProfileState(PlayerMode.ADVENTURE, usableProfile = true, pendingOrQuarantined = false),
                fixture.state(),
            )
            assertNull(fixture.records.saved?.transition)
        }
    }

    @Test
    fun doesNotReplayAForcedLoginAssignmentCancelledByAnotherPlugin() {
        ModeFixture(GameMode.ADVENTURE).runCase { fixture ->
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

            assertEquals(
                ProfileState(PlayerMode.ADVENTURE, usableProfile = true, pendingOrQuarantined = false),
                fixture.state(),
            )
            assertEquals(saved, fixture.records.saved)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
        }
    }

    @Test
    fun retainsAppliedJournalWhenTheSourceSnapshotCannotBeRestored() {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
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
            val applied = checkNotNull(prepared.transition).copy(phase = ProfileTransition.Phase.APPLIED)
            val journal = prepared.copy(transition = applied)

            fixture.disconnect()
            fixture.records.write(fixture.player.uniqueId, journal)
            fixture.rejoin()

            assertEquals(journal, fixture.records.saved)
            assertTrue(fixture.records.quarantined)
            assertEquals(
                ProfileState(PlayerMode.SPECTATOR, usableProfile = false, pendingOrQuarantined = true),
                fixture.state(),
            )
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
            assertEquals(0, fixture.inventoryWrites)
        }
    }

    @Test
    fun lateNeighborCancellationRestoresTheRecordAndLeavesTheLiveProfileUntouched() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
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
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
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
            assertEquals(
                ProfileState(PlayerMode.SURVIVAL, usableProfile = true, pendingOrQuarantined = false),
                fixture.state(),
            )
            val creative = requireNotNull(fixture.records.saved).inactive.getValue(PlayerMode.CREATIVE)
            assertEquals(INITIAL_EXPERIENCE, creative.totalExperience)
        }
    }

    @Test
    fun replaysForcedLoginOnlyAfterAnOrdinaryDeathResetsExperience() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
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

            assertEquals(
                ProfileState(PlayerMode.ADVENTURE, usableProfile = true, pendingOrQuarantined = false),
                fixture.state(),
            )
            val survival = requireNotNull(fixture.records.saved).inactive.getValue(PlayerMode.SURVIVAL)
            assertEquals(0, survival.totalExperience)
            assertNull(fixture.records.saved?.transition)
            assertFalse(fixture.records.quarantined)
        }
    }

    @Test
    fun recoversTheExperienceOfAnAliveLoginSavedBeforePostRespawn() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            fixture.disconnect()
            fixture.resetOnRespawn()
            fixture.protectedDeath = true
            assertFalse(fixture.changeMode(GameMode.ADVENTURE, Cause.DEFAULT_GAMEMODE))
            fixture.rejoin()

            assertEquals(
                ProfileState(PlayerMode.ADVENTURE, usableProfile = true, pendingOrQuarantined = false),
                fixture.state(),
            )
            val survival = requireNotNull(fixture.records.saved).inactive.getValue(PlayerMode.SURVIVAL)
            assertEquals(INITIAL_LEVEL, survival.level)
            assertEquals(INITIAL_EXPERIENCE, survival.totalExperience)
            assertEquals(0.375f, survival.progress)
            assertFalse(fixture.protectedDeath)
            assertFalse(fixture.records.quarantined)
        }
    }

    @Test
    fun corruptExperienceAfterRespawnLeavesTheMarkerAndQuarantinesOnce() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            val saved = fixture.records.saved
            val invalid = intArrayOf(INITIAL_LEVEL, 0.5f.toRawBits(), -1)
            fixture.protectedExperience = invalid.copyOf()
            fixture.protectedDeath = true
            fixture.resetOnRespawn()
            val warnings = RespawnWarnings()
            fixture.logger.addHandler(warnings)
            try {
                fixture.postDeathRespawn()
            } finally {
                fixture.logger.removeHandler(warnings)
            }

            assertEquals(0, fixture.level)
            assertEquals(0, fixture.experience)
            assertTrue(fixture.protectedDeath)
            assertArrayEquals(invalid, fixture.protectedExperience)
            assertEquals(saved, fixture.records.saved)
            assertTrue(fixture.records.quarantined)
            assertTrue(fixture.state().pendingOrQuarantined)
            assertTrue(warnings.messages.single().contains("invalid protected death experience"))
        }
    }

    private class RespawnWarnings : Handler() {
        val messages = mutableListOf<String>()

        override fun publish(record: LogRecord) {
            messages += record.message
        }

        override fun flush() = Unit

        override fun close() = Unit
    }

    @Test
    fun preservesCorruptProtectedDeathExperienceInQuarantine() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            val saved = fixture.records.saved
            fixture.disconnect()
            fixture.protectedDeath = true
            fixture.protectedExperience = intArrayOf(INITIAL_LEVEL, Float.NaN.toRawBits(), INITIAL_EXPERIENCE)
            fixture.rejoin()

            assertEquals(saved, fixture.records.saved)
            assertEquals(INITIAL_EXPERIENCE, fixture.experience)
            assertTrue(fixture.protectedDeath)
            assertTrue(fixture.records.quarantined)
            assertEquals(
                ProfileState(PlayerMode.SPECTATOR, usableProfile = false, pendingOrQuarantined = true),
                fixture.state(),
            )
        }
    }

    @Test
    fun worldFallbackUsesRegularProfileTransitionWithoutTheSurvivalGrant() {
        ModeFixture(GameMode.CREATIVE, deniedMode = PlayerMode.SURVIVAL).runCase { fixture ->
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
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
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
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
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
            assertEquals(
                ProfileState(PlayerMode.SURVIVAL, usableProfile = true, pendingOrQuarantined = false),
                fixture.state(),
            )
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun cancelledWorldFallbackSettlesWithoutSchedulingAnotherFallback() {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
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
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            fixture.reportEffectsAfterRemoval = true
            assertTrue(fixture.changeMode(GameMode.CREATIVE, Cause.COMMAND))
            val prepared = checkNotNull(fixture.records.saved)
            val pending = checkNotNull(prepared.transition)
            assertEquals(ProfileTransition.Phase.PREPARED, pending.phase)
            assertEquals(INITIAL_LEVEL, pending.sourceSnapshot.level)
            fixture.runNextTick()

            assertEquals(prepared, fixture.records.saved)
            assertEquals(
                ProfileState(PlayerMode.SPECTATOR, usableProfile = false, pendingOrQuarantined = true),
                fixture.state(),
            )
            assertTrue(fixture.records.quarantined)
        }
    }
}
