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
            val reads = fixture.inventoryReads

            assertFalse(fixture.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            assertEquals(reads, fixture.inventoryReads)
            assertEquals(invalid, fixture.records.saved)
            assertTrue(fixture.records.quarantined)
            assertEquals(0, fixture.inventoryWrites)
        }
    }

    @Test
    fun pendingIsVisibleDuringSaveAndDisconnectDuringCloseLeavesTheJournalForRejoin() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            val observations = mutableListOf<ProfileState>()
            fixture.records.beforeWrite = { observations.add(fixture.state()) }
            assertTrue(fixture.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            val pending = checkNotNull(fixture.records.saved)
            fixture.onClose = {
                observations.add(fixture.state())
                fixture.disconnect()
            }
            fixture.runNextTick()

            assertEquals(
                listOf(ProfileState.Unavailable(PlayerMode.SURVIVAL), ProfileState.Unavailable(PlayerMode.ADVENTURE)),
                observations,
            )
            assertEquals(pending, fixture.records.saved)
            assertEquals(0, fixture.inventoryWrites)
            assertFalse(fixture.records.quarantined)

            fixture.onClose = {}
            fixture.rejoin()
            assertTrue(fixture.state().readyFor(PlayerMode.ADVENTURE))
            assertEquals(1, fixture.inventoryWrites)
            assertEquals(pending.transition?.generation, fixture.records.saved?.generation)
        }
    }

    @Test
    fun aDelayedCompletionCannotConsumeAReplacementGeneration() {
        checkReplacement(expectedInventoryWrites = 0) { _, replace -> replace() }
    }

    @Test
    fun replacingTheJournalDuringClosePreventsApplication() {
        checkReplacement(expectedInventoryWrites = 0) { fixture, replace -> fixture.onClose = replace }
    }

    @Test
    fun replacingTheJournalDuringEffectCleanupPreventsTheAppliedCheckpoint() {
        checkReplacement(expectedInventoryWrites = 1) { fixture, replace ->
            fixture.onEffectRead = {
                fixture.onEffectRead = {}
                replace()
            }
        }
    }

    private fun checkReplacement(
        expectedInventoryWrites: Int,
        arrange: (ModeFixture, () -> Unit) -> Unit,
    ) {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            assertTrue(fixture.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            val pending = checkNotNull(fixture.records.saved)
            val transition = checkNotNull(pending.transition)
            val replacement = pending.copy(generation = 1, transition = transition.copy(generation = 2))
            assertTrue(replacement.isValid())
            val writes = fixture.records.writes
            arrange(fixture) { fixture.records.write(fixture.player.uniqueId, replacement) }
            fixture.runNextTick()

            assertEquals(expectedInventoryWrites, fixture.inventoryWrites)
            assertEquals(replacement, fixture.records.saved)
            assertEquals(writes + 1, fixture.records.writes)
            assertTrue(fixture.records.quarantined)
            assertTrue(fixture.state().pendingOrQuarantined)
        }
    }

    @Test
    fun respawnSettlesOnlyTheFirstAttemptBeforeTheNextTick() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            assertTrue(fixture.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            fixture.profiles.beginRespawn(fixture.player)
            fixture.postDeathRespawn()
            assertTrue(fixture.state().readyFor(PlayerMode.ADVENTURE))
            assertEquals(1, fixture.inventoryWrites)

            assertTrue(fixture.changeMode(GameMode.SURVIVAL, Cause.COMMAND))
            skipObsoleteCallback(fixture)
            fixture.runNextTick()
            assertTrue(fixture.state().readyFor(PlayerMode.SURVIVAL))
            assertEquals(2, fixture.inventoryWrites)
        }
    }

    @Test
    fun cancelledAttemptCannotFinishAnIdenticalRetryWithTheSameGeneration() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            val veto = Veto()
            fixture.events.register(veto)
            assertFalse(fixture.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            val first = checkNotNull(fixture.records.saved)
            fixture.profiles.beginRespawn(fixture.player)
            fixture.postDeathRespawn()
            assertTrue(fixture.state().readyFor(PlayerMode.SURVIVAL))

            veto.enabled = false
            assertTrue(fixture.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            assertEquals(first, fixture.records.saved)
            skipObsoleteCallback(fixture)
            fixture.runNextTick()
            assertTrue(fixture.state().readyFor(PlayerMode.ADVENTURE))
            assertEquals(1, fixture.inventoryWrites)
        }
    }

    @Test
    fun obsoleteCallbackCannotClearALaterVetoedJournal() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            assertTrue(fixture.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            fixture.profiles.beginRespawn(fixture.player)
            fixture.postDeathRespawn()
            fixture.events.register(Veto())
            assertFalse(fixture.changeMode(GameMode.SURVIVAL, Cause.COMMAND))

            skipObsoleteCallback(fixture)
            fixture.runNextTick()
            assertNull(fixture.records.saved?.transition)
            assertTrue(fixture.state().readyFor(PlayerMode.ADVENTURE))
            assertEquals(1, fixture.inventoryWrites)
        }
    }

    @Test
    fun settledAttemptStillChecksTheCurrentWorldPolicyAfterProtectedRespawn() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            settleCreativeDuringRespawn(fixture)
            fixture.restrictCreativeInCurrentWorld()
            fixture.runNextTick()

            assertEquals(GameMode.SURVIVAL, fixture.mode)
            val fallback = checkNotNull(fixture.records.saved?.transition)
            assertEquals(PlayerMode.SURVIVAL, fallback.target)
            assertEquals(1, fixture.inventoryWrites)
            fixture.runNextTick()
            assertTrue(fixture.state().readyFor(PlayerMode.SURVIVAL))
            assertEquals(2, fixture.inventoryWrites)
        }
    }

    @Test
    fun obsoleteWorldCheckCannotSwitchARejoinedSessionUsingTheSamePlayer() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            settleCreativeDuringRespawn(fixture)
            fixture.disconnect()
            fixture.rejoin()
            val writes = fixture.records.writes
            fixture.restrictCreativeInCurrentWorld()
            fixture.runNextTick()

            assertEquals(GameMode.CREATIVE, fixture.mode)
            assertEquals(writes, fixture.records.writes)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    private fun settleCreativeDuringRespawn(fixture: ModeFixture) {
        assertTrue(fixture.changeMode(GameMode.CREATIVE, Cause.COMMAND))
        fixture.protectedExperience = intArrayOf(fixture.level, 0f.toRawBits(), fixture.experience)
        fixture.protectedDeath = true
        fixture.resetOnRespawn()
        fixture.postDeathRespawn()
        assertFalse(fixture.protectedDeath)
        assertTrue(fixture.state().readyFor(PlayerMode.CREATIVE))
        assertEquals(1, fixture.inventoryWrites)
    }

    private fun skipObsoleteCallback(fixture: ModeFixture) {
        val pending = checkNotNull(fixture.records.saved)
        assertEquals(ProfileTransition.Phase.PREPARED, pending.transition?.phase)
        val writes = fixture.records.writes
        val applications = fixture.inventoryWrites
        fixture.runNextTick()

        assertEquals(pending, fixture.records.saved)
        assertEquals(writes, fixture.records.writes)
        assertEquals(applications, fixture.inventoryWrites)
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
