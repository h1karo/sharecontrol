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
import ru.h1karo.sharecontrol.core.profiles.inventory.InventorySnapshot

internal class PendingProfileTest {
    @Test
    fun rejectsWrongTargetSizeBeforeCapturingTheSource() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            val saved = checkNotNull(fixture.records.saved)
            val target = saved.inactive.getValue(PlayerMode.ADVENTURE)
            val wrongSize = InventorySnapshot.empty(target.slots.size + 1)
            val invalid = saved.copy(inactive = saved.inactive + (PlayerMode.ADVENTURE to wrongSize))
            fixture.records.write(fixture.player.uniqueId, invalid)
            val reads = fixture.actor.inventoryReads

            assertFalse(fixture.actor.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            assertEquals(reads, fixture.actor.inventoryReads)
            assertEquals(invalid, fixture.records.saved)
            assertTrue(fixture.records.quarantined)
            assertEquals(0, fixture.actor.inventoryWrites)
        }
    }

    @Test
    fun pendingIsVisibleDuringSaveAndDisconnectDuringCloseLeavesTheJournalForRejoin() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            val observations = mutableListOf<ProfileState>()
            fixture.records.beforeWrite = { observations.add(fixture.state()) }
            assertTrue(fixture.actor.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            val pending = checkNotNull(fixture.records.saved)
            fixture.actor.onClose = {
                observations.add(fixture.state())
                fixture.actor.disconnect()
            }
            fixture.runNextTick()

            assertEquals(
                listOf(ProfileState.Unavailable(PlayerMode.SURVIVAL), ProfileState.Unavailable(PlayerMode.ADVENTURE)),
                observations,
            )
            assertEquals(pending, fixture.records.saved)
            assertEquals(0, fixture.actor.inventoryWrites)
            assertFalse(fixture.records.quarantined)

            fixture.actor.onClose = {}
            fixture.actor.rejoin()
            assertTrue(fixture.state().readyFor(PlayerMode.ADVENTURE))
            assertEquals(1, fixture.actor.inventoryWrites)
            assertEquals(pending.transition?.generation, fixture.records.saved?.generation)
        }
    }

    @Test
    fun aDelayedCompletionCannotConsumeAReplacementGeneration() {
        checkReplacement(expectedInventoryWrites = 0) { _, replace -> replace() }
    }

    @Test
    fun replacingTheJournalDuringClosePreventsApplication() {
        checkReplacement(expectedInventoryWrites = 0) { fixture, replace -> fixture.actor.onClose = replace }
    }

    @Test
    fun replacingTheJournalDuringEffectCleanupPreventsTheAppliedCheckpoint() {
        checkReplacement(expectedInventoryWrites = 1) { fixture, replace ->
            fixture.actor.onEffectRead = {
                fixture.actor.onEffectRead = {}
                replace()
            }
        }
    }

    private fun checkReplacement(
        expectedInventoryWrites: Int,
        arrange: (ModeFixture, () -> Unit) -> Unit,
    ) {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            assertTrue(fixture.actor.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            val pending = checkNotNull(fixture.records.saved)
            val transition = checkNotNull(pending.transition)
            val replacement = pending.copy(generation = 1, transition = transition.copy(generation = 2))
            assertTrue(replacement.isValid())
            val writes = fixture.records.writes
            arrange(fixture) { fixture.records.write(fixture.player.uniqueId, replacement) }
            fixture.runNextTick()

            assertEquals(expectedInventoryWrites, fixture.actor.inventoryWrites)
            assertEquals(replacement, fixture.records.saved)
            assertEquals(writes + 1, fixture.records.writes)
            assertTrue(fixture.records.quarantined)
            assertTrue(fixture.state().pendingOrQuarantined)
        }
    }

    @Test
    fun respawnSettlesOnlyTheFirstAttemptBeforeTheNextTick() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            assertTrue(fixture.actor.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            fixture.profiles.beginRespawn(fixture.player)
            fixture.postDeathRespawn()
            assertTrue(fixture.state().readyFor(PlayerMode.ADVENTURE))
            assertEquals(1, fixture.actor.inventoryWrites)

            assertTrue(fixture.actor.changeMode(GameMode.SURVIVAL, Cause.COMMAND))
            skipObsoleteCallback(fixture)
            fixture.runNextTick()
            assertTrue(fixture.state().readyFor(PlayerMode.SURVIVAL))
            assertEquals(2, fixture.actor.inventoryWrites)
        }
    }

    @Test
    fun cancelledAttemptCannotFinishAnIdenticalRetryWithTheSameGeneration() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            val veto = Veto()
            fixture.events.register(veto)
            assertFalse(fixture.actor.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            val first = checkNotNull(fixture.records.saved)
            fixture.profiles.beginRespawn(fixture.player)
            fixture.postDeathRespawn()
            assertTrue(fixture.state().readyFor(PlayerMode.SURVIVAL))

            veto.enabled = false
            assertTrue(fixture.actor.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            assertEquals(first, fixture.records.saved)
            skipObsoleteCallback(fixture)
            fixture.runNextTick()
            assertTrue(fixture.state().readyFor(PlayerMode.ADVENTURE))
            assertEquals(1, fixture.actor.inventoryWrites)
        }
    }

    @Test
    fun cancelledAttemptCannotFinishTheSameGenerationAfterRejoiningWithTheSamePlayer() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            val veto = Veto()
            fixture.events.register(veto)
            assertFalse(fixture.actor.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            val first = checkNotNull(fixture.records.saved)
            fixture.actor.disconnect()
            fixture.actor.rejoin()
            veto.enabled = false

            assertTrue(fixture.actor.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            assertEquals(first, fixture.records.saved)
            skipObsoleteCallback(fixture)
            assertTrue(fixture.recoveries.isEmpty())

            fixture.runNextTick()
            assertTrue(fixture.state().readyFor(PlayerMode.ADVENTURE))
            assertEquals(1, fixture.actor.inventoryWrites)
            assertEquals(listOf(GameMode.ADVENTURE), fixture.recoveries)
        }
    }

    @Test
    fun obsoleteCallbackCannotClearALaterVetoedJournal() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            assertTrue(fixture.actor.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            fixture.profiles.beginRespawn(fixture.player)
            fixture.postDeathRespawn()
            fixture.events.register(Veto())
            assertFalse(fixture.actor.changeMode(GameMode.SURVIVAL, Cause.COMMAND))

            skipObsoleteCallback(fixture)
            fixture.runNextTick()
            assertNull(fixture.records.saved?.transition)
            assertTrue(fixture.state().readyFor(PlayerMode.ADVENTURE))
            assertEquals(1, fixture.actor.inventoryWrites)
        }
    }

    @Test
    fun settledAttemptStillChecksTheCurrentWorldPolicyAfterProtectedRespawn() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            settleCreativeDuringRespawn(fixture)
            fixture.restrictCreativeInCurrentWorld()
            fixture.runNextTick()

            assertEquals(GameMode.SURVIVAL, fixture.actor.mode)
            val fallback = checkNotNull(fixture.records.saved?.transition)
            assertEquals(PlayerMode.SURVIVAL, fallback.target)
            assertEquals(1, fixture.actor.inventoryWrites)
            fixture.runNextTick()
            assertTrue(fixture.state().readyFor(PlayerMode.SURVIVAL))
            assertEquals(2, fixture.actor.inventoryWrites)
        }
    }

    @Test
    fun obsoleteWorldCheckCannotSwitchARejoinedSessionUsingTheSamePlayer() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            settleCreativeDuringRespawn(fixture)
            fixture.actor.disconnect()
            fixture.actor.rejoin()
            val writes = fixture.records.writes
            fixture.restrictCreativeInCurrentWorld()
            fixture.runNextTick()

            assertEquals(GameMode.CREATIVE, fixture.actor.mode)
            assertEquals(writes, fixture.records.writes)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    private fun settleCreativeDuringRespawn(fixture: ModeFixture) {
        assertTrue(fixture.actor.changeMode(GameMode.CREATIVE, Cause.COMMAND))
        fixture.actor.protectExperience()
        fixture.resetOnRespawn()
        fixture.postDeathRespawn()
        assertFalse(fixture.actor.protectedDeath)
        assertTrue(fixture.state().readyFor(PlayerMode.CREATIVE))
        assertEquals(1, fixture.actor.inventoryWrites)
    }

    private fun skipObsoleteCallback(fixture: ModeFixture) {
        val pending = checkNotNull(fixture.records.saved)
        assertEquals(ProfileTransition.Phase.PREPARED, pending.transition?.phase)
        val writes = fixture.records.writes
        val applications = fixture.actor.inventoryWrites
        fixture.runNextTick()

        assertEquals(pending, fixture.records.saved)
        assertEquals(writes, fixture.records.writes)
        assertEquals(applications, fixture.actor.inventoryWrites)
        assertTrue(fixture.state().pendingOrQuarantined)
    }

    private class Veto : Listener {
        var enabled = true

        @EventHandler(priority = EventPriority.MONITOR)
        fun cancel(event: PlayerGameModeChangeEvent) {
            if (enabled) {
                event.isCancelled = true
            }
        }
    }
}
