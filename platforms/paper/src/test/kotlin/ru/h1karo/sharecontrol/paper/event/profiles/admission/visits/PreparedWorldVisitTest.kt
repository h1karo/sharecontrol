// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission.visits

import org.bukkit.GameMode
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.profiles.ProfileTransition
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModeFixture
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModePlayer
import ru.h1karo.sharecontrol.paper.event.profiles.admission.NestedSwitch
import ru.h1karo.sharecontrol.paper.event.profiles.admission.die
import ru.h1karo.sharecontrol.paper.event.profiles.admission.respawn

internal class PreparedWorldVisitTest {
    @Test
    fun leavingDuringCheckpointCleanupRollsBackTheForcedSwitch() {
        ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL).runCase { fixture ->
            val home = fixture.player.world
            val original = fixture.records.saved
            val order = restartUse(fixture) { fixture.actor.enterWorld(home) }
            fixture.actor.enterRestrictedWorld()

            assertEquals(home.uid, fixture.player.world.uid)
            assertEquals(listOf(GameMode.SURVIVAL), order.requests)
            assertEquals(GameMode.CREATIVE, fixture.actor.mode)
            assertFalse(fixture.state().ready)
            fixture.runNextTick()

            assertEquals(original, fixture.records.saved)
            assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), fixture.state())
            assertEquals(ModePlayer.INITIAL_EXPERIENCE, fixture.actor.experience)
            assertEquals(ModePlayer.INITIAL_SLOT, fixture.actor.slot)
            assertEquals(0, fixture.actor.inventoryWrites)
            assertTrue(fixture.actor.replies.isEmpty())
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun returningDuringCheckpointCleanupGetsOneNewRequestAfterRollback() = checkReturn(veto = false)

    @Test
    fun vetoOfTheNewRequestAfterRollbackStands() = checkReturn(veto = true)

    private fun checkReturn(veto: Boolean) {
        ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL).runCase { fixture ->
            val home = fixture.player.world
            val original = fixture.records.saved
            val order =
                restartUse(fixture) {
                    val restricted = fixture.player.world
                    fixture.actor.enterWorld(home)
                    fixture.actor.enterWorld(restricted)
                }
            order.vetoSecond = veto
            fixture.actor.enterRestrictedWorld()

            assertEquals(listOf(GameMode.SURVIVAL), order.requests)
            assertEquals(GameMode.CREATIVE, fixture.actor.mode)
            fixture.runNextTick()
            assertEquals(listOf(GameMode.SURVIVAL, GameMode.SURVIVAL), order.requests)

            if (veto) {
                assertEquals(original, fixture.records.saved)
                assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), fixture.state())
                assertEquals(1, fixture.actor.replies.size)
                assertEquals(0, fixture.actor.inventoryWrites)
            } else {
                assertSurvival(fixture)
            }

            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun unchangedVisitCanFinishThePreparedSwitch() {
        ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL).runCase { fixture ->
            val order = restartUse(fixture) {}
            fixture.actor.enterRestrictedWorld()
            assertEquals(listOf(GameMode.SURVIVAL), order.requests)
            assertSurvival(fixture)
        }
    }

    @Test
    fun nestedSurvivalWithPersonalPermissionCanFinishInTheNewWorld() {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
            val home = fixture.player.world
            val order = restartUse(fixture) { fixture.actor.enterWorld(home) }
            fixture.events.register(NestedSwitch(GameMode.SURVIVAL, vetoNested = false))
            fixture.actor.enterRestrictedWorld()

            assertEquals(home.uid, fixture.player.world.uid)
            assertEquals(listOf(GameMode.SURVIVAL, GameMode.SURVIVAL), order.requests)
            assertSurvival(fixture)
        }
    }

    @Test
    fun respawnInsideTheCheckpointKeepsTheVetoOnTheSameVisit() {
        ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL).runCase { fixture ->
            fixture.registerDeathListener()
            val order = RestartUse(fixture.actor)
            fixture.events.register(order)
            fixture.actor.onUseFinished = {
                val transition = checkNotNull(fixture.records.saved?.transition)
                assertEquals(ProfileTransition.Phase.PREPARED, transition.phase)
                order.first.isCancelled = true
                fixture.die()
                fixture.respawn()
                assertEquals(listOf(GameMode.SURVIVAL), order.requests)
            }
            fixture.actor.enterRestrictedWorld()
            fixture.runNextTick()

            assertEquals(listOf(GameMode.SURVIVAL), order.requests)
            assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), fixture.state())
            assertNull(fixture.records.saved?.transition)
            assertEquals(ModePlayer.INITIAL_EXPERIENCE, fixture.actor.experience)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    private fun assertSurvival(fixture: ModeFixture) {
        assertEquals(GameMode.SURVIVAL, fixture.actor.mode)
        fixture.runNextTick()
        assertEquals(ProfileState.admitted(PlayerMode.SURVIVAL), fixture.state())
        assertNull(fixture.records.saved?.transition)
        assertEquals(1, fixture.actor.inventoryWrites)
        assertFalse(fixture.hasScheduledTransition())
    }

    private fun restartUse(
        fixture: ModeFixture,
        afterCheckpoint: () -> Unit,
    ): RestartUse {
        val order = RestartUse(fixture.actor)
        fixture.events.register(order)
        fixture.actor.onUseFinished = {
            val transition = checkNotNull(fixture.records.saved?.transition)
            assertEquals(ProfileTransition.Phase.PREPARED, transition.phase)
            assertEquals(PlayerMode.SURVIVAL, transition.target)
            afterCheckpoint()
        }
        return order
    }

    private class RestartUse(
        private val actor: ModePlayer,
    ) : Listener {
        val requests = mutableListOf<GameMode>()
        var vetoSecond = false
        lateinit var first: PlayerGameModeChangeEvent

        @EventHandler(priority = EventPriority.LOW)
        fun onRequest(event: PlayerGameModeChangeEvent) {
            requests += event.newGameMode
            if (requests.size == 1) {
                first = event
                actor.activeItem = true
            } else if (vetoSecond) {
                event.isCancelled = true
            }
        }
    }
}
