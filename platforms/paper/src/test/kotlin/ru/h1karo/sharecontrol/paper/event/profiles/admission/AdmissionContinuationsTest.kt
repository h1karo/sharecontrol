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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.context.PlayerMode

internal class AdmissionContinuationsTest {
    @Test
    fun restartedFeatureRejectsOldCompletionAndAcceptsNewWork() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            assertTrue(fixture.actor.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            val pending = fixture.records.saved
            fixture.continuations.detach()
            fixture.continuations.attach()
            fixture.runNextTick()

            assertEquals(pending, fixture.records.saved)
            assertEquals(0, fixture.actor.inventoryWrites)
            assertTrue(fixture.recoveries.isEmpty())

            fixture.postDeathRespawn()
            assertTrue(fixture.actor.changeMode(GameMode.SURVIVAL, Cause.COMMAND))
            fixture.runNextTick()
            assertTrue(fixture.state().readyFor(PlayerMode.SURVIVAL))
            assertEquals(listOf(GameMode.SURVIVAL), fixture.recoveries)
        }
    }

    @Test
    fun deathBeforeDeliveryLeavesApplicationForPostRespawn() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            assertTrue(fixture.actor.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            fixture.actor.dead = true
            fixture.runNextTick()
            assertEquals(0, fixture.actor.inventoryWrites)
            assertTrue(fixture.recoveries.isEmpty())

            fixture.actor.protectExperience()
            fixture.resetOnRespawn()
            fixture.postDeathRespawn()
            assertFalse(fixture.actor.protectedDeath)
            assertTrue(fixture.state().readyFor(PlayerMode.ADVENTURE))
            assertEquals(1, fixture.actor.inventoryWrites)
        }
    }

    @Test
    fun detachDuringInventoryCloseStopsWorldEnforcementAndRecovery() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            assertTrue(fixture.actor.changeMode(GameMode.CREATIVE, Cause.COMMAND))
            fixture.restrictCreativeInCurrentWorld()
            fixture.actor.onClose = fixture.continuations::detach
            fixture.runNextTick()

            assertEquals(1, fixture.actor.inventoryWrites)
            assertEquals(GameMode.CREATIVE, fixture.actor.mode)
            assertTrue(fixture.recoveries.isEmpty())
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun disabledPluginCannotResumeAReservedWorldChange() {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
            fixture.inventoryUses.reserveUntilTickEnd(fixture.player)
            fixture.actor.enterRestrictedWorld()
            fixture.inventoryUses.clear()
            fixture.enabled = false
            fixture.runNextTick()

            assertEquals(GameMode.CREATIVE, fixture.actor.mode)
            assertTrue(fixture.recoveries.isEmpty())
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun worldRetryChecksSessionEvenWhenTheServerReusesThePlayer() {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
            fixture.inventoryUses.reserveUntilTickEnd(fixture.player)
            fixture.actor.enterRestrictedWorld()
            fixture.actor.disconnect()
            fixture.actor.rejoin()
            fixture.inventoryUses.clear()

            fixture.runNextTick()
            assertEquals(GameMode.CREATIVE, fixture.actor.mode)
            assertTrue(fixture.recoveries.isEmpty())
            fixture.runNextTick()
            assertTrue(fixture.state().readyFor(PlayerMode.SURVIVAL))
            assertEquals(listOf(GameMode.SURVIVAL), fixture.recoveries)
        }
    }

    @Test
    fun replacingThePlayerBeforeDeliverySkipsCompletionAndRecovery() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            val previous = fixture.actor
            assertTrue(previous.changeMode(GameMode.ADVENTURE, Cause.COMMAND))
            fixture.replacePlayer()
            fixture.actor.online = true
            fixture.runNextTick()

            assertEquals(0, previous.inventoryWrites)
            assertTrue(fixture.recoveries.isEmpty())
            fixture.actor.rejoin()
            assertTrue(fixture.state().readyFor(PlayerMode.ADVENTURE))
            assertEquals(1, fixture.actor.inventoryWrites)
        }
    }

    @Test
    fun settledRequestRechecksPolicyOnceEvenWhenTheWorldFallbackIsVetoedEarly() {
        ModeFixture(GameMode.SURVIVAL).runCase { fixture ->
            assertTrue(fixture.actor.changeMode(GameMode.CREATIVE, Cause.COMMAND))
            fixture.actor.protectExperience()
            fixture.resetOnRespawn()
            fixture.postDeathRespawn()
            val settled = fixture.records.saved

            fixture.restrictCreativeInCurrentWorld()
            val veto = EarlyVeto()
            fixture.events.register(veto)
            fixture.runNextTick()

            assertEquals(listOf(GameMode.SURVIVAL), veto.requests)
            assertFalse(fixture.hasScheduledTransition())
            assertEquals(settled, fixture.records.saved)
            assertTrue(fixture.state().readyFor(PlayerMode.CREATIVE))
            assertEquals(1, fixture.actor.inventoryWrites)
        }
    }

    @Test
    fun earlyWorldVetoDoesNotRetryOrGrantAnOrdinarySurvivalRequest() {
        ModeFixture(GameMode.CREATIVE, deniedMode = PlayerMode.SURVIVAL).runCase { fixture ->
            val veto = EarlyVeto()
            fixture.events.register(veto)
            val original = fixture.records.saved
            fixture.actor.enterRestrictedWorld()
            assertFalse(fixture.hasScheduledTransition())
            assertEquals(GameMode.CREATIVE, fixture.actor.mode)

            veto.enabled = false
            assertFalse(fixture.actor.changeMode(GameMode.SURVIVAL, Cause.PLUGIN))
            assertEquals(original, fixture.records.saved)
            assertEquals(0, fixture.actor.inventoryWrites)
        }
    }

    @Test
    fun earlyPersonalVetoStopsRestrictedLoginBeforeWorldFallback() {
        ModeFixture(
            GameMode.CREATIVE,
            deniedMode = PlayerMode.CREATIVE,
            initialWorld = "restricted",
            joinImmediately = false,
        ).runCase { fixture ->
            val veto = EarlyVeto()
            fixture.events.register(veto)
            fixture.actor.rejoin()

            assertEquals(listOf(GameMode.SURVIVAL), veto.requests)
            assertEquals(1, fixture.actor.kicks.size)
            assertTrue(fixture.state().pendingOrQuarantined)
            assertFalse(fixture.records.quarantined)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    private class EarlyVeto : Listener {
        var enabled = true
        val requests = mutableListOf<GameMode>()

        @EventHandler(priority = EventPriority.HIGH)
        fun veto(event: PlayerGameModeChangeEvent) {
            requests += event.newGameMode
            event.isCancelled = enabled
        }
    }
}
