// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerRespawnEvent
import org.bukkit.event.player.PlayerRespawnEvent.RespawnReason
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

internal class RespawnFallbackTest {
    @Test
    fun respawnBeforeTickConsumesOnlyTheVetoedAttempt() {
        withPendingFallback { fixture, order ->
            fixture.die()
            fixture.respawn()
            assertRolledBack(fixture, order)
            fixture.runNextTick()
            assertRolledBack(fixture, order)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun tickWhileDeadLeavesTheSameVisitForRespawn() {
        withPendingFallback { fixture, order ->
            fixture.die()
            fixture.runNextTick()
            assertPending(fixture, order, GameMode.SURVIVAL)
            assertTrue(fixture.recoveries.isEmpty())
            fixture.respawn()
            assertRolledBack(fixture, order)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun independentDeathAfterRollbackGetsAFreshFallback() {
        withPendingFallback { fixture, order ->
            fixture.runNextTick()
            assertRolledBack(fixture, order)
            fixture.die()
            fixture.respawn()
            assertFreshFallback(fixture, order, GameMode.SURVIVAL)
        }
    }

    @Test
    fun vetoedAdventureStillChecksTheWorldAtRespawn() {
        withPendingFallback(GameMode.ADVENTURE) { fixture, order ->
            fixture.die()
            fixture.runNextTick()
            fixture.respawn()
            assertFreshFallback(fixture, order, GameMode.ADVENTURE)
        }
    }

    @Test
    fun returningToTheOriginalWorldBeforeRespawnStartsANewVisit() {
        withPendingFallback { fixture, order ->
            val original = fixture.player.world
            fixture.die()
            fixture.actor.enterRestrictedWorld()
            fixture.actor.enterWorld(original)
            fixture.runNextTick()
            assertPending(fixture, order, GameMode.SURVIVAL)
            fixture.respawn()
            assertFreshFallback(fixture, order, GameMode.SURVIVAL)
        }
    }

    @Test
    fun oldTickCannotRepeatAVetoedFallbackFromTheReturnVisit() {
        withPendingFallback { fixture, order ->
            val original = fixture.player.world
            fixture.die()
            fixture.actor.enterRestrictedWorld()
            fixture.actor.enterWorld(original)
            val retry = NestedSwitch(GameMode.SURVIVAL, vetoNested = false)
            fixture.events.register(retry)

            fixture.respawn()
            assertEquals(listOf(GameMode.SURVIVAL, GameMode.SURVIVAL), retry.requests)
            assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), fixture.state())
            assertNull(fixture.records.saved?.transition)
            val writes = fixture.records.writes
            fixture.runNextTick()

            assertEquals(List(4) { GameMode.SURVIVAL }, order.requests)
            assertEquals(writes, fixture.records.writes)
            assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), fixture.state())
            assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
            assertEquals(0, fixture.actor.inventoryWrites)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun endPortalArrivalAndPostRespawnShareOneCheck() {
        ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL).runCase { fixture ->
            fixture.registerDeathListener()
            val requests = mutableListOf<GameMode>()
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.LOWEST)
                    fun vetoFirst(event: PlayerGameModeChangeEvent) {
                        requests += event.newGameMode
                        event.isCancelled = requests.size == 1
                    }
                },
            )
            val player = fixture.player
            val spawn = Location(fixture.actor.createWorld("restricted"), 0.0, 64.0, 0.0)
            val reason = RespawnReason.END_PORTAL
            fixture.events.dispatch(PlayerRespawnEvent(player, spawn, false, false, false, reason))
            fixture.actor.enterWorld(checkNotNull(spawn.world))
            assertEquals(listOf(GameMode.SURVIVAL), requests)
            fixture.events.dispatch(PlayerPostRespawnEvent(player, spawn, false, false, false, reason))

            assertEquals(listOf(GameMode.SURVIVAL), requests)
            assertFalse(fixture.hasScheduledTransition())
            assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), fixture.state())
            assertNull(fixture.records.saved?.transition)
            assertEquals(1, fixture.actor.replies.size)
            fixture.respawn(reason)
            assertEquals(listOf(GameMode.SURVIVAL, GameMode.SURVIVAL), requests)
            fixture.runNextTick()
            assertEquals(ProfileState.admitted(PlayerMode.SURVIVAL), fixture.state())
        }
    }

    @Test
    fun lateEndPortalStartsAFreshAttemptThatTheOldTickCannotFinish() {
        withPendingFallback { fixture, order ->
            val original = fixture.records.saved
            fixture.die()
            fixture.respawn()
            assertRolledBack(fixture, order)

            fixture.respawn(RespawnReason.END_PORTAL)
            assertEquals(original, fixture.records.saved)
            val writes = fixture.records.writes
            fixture.runNextTick()
            assertEquals(writes, fixture.records.writes)
            assertEquals(original, fixture.records.saved)
            assertEquals(0, fixture.actor.inventoryWrites)
            assertFreshFallback(fixture, order, GameMode.SURVIVAL)
        }
    }

    @Test
    fun ordinaryRespawnWithoutAProtectedDeathStillChecksTheWorld() {
        withPendingFallback { fixture, order ->
            val player = fixture.player
            val spawn = Location(player.world, 0.0, 64.0, 0.0)
            fixture.events.dispatch(PlayerRespawnEvent(player, spawn, false, false, false, RespawnReason.DEATH))
            fixture.events.dispatch(PlayerPostRespawnEvent(player, spawn, false, false, false, RespawnReason.DEATH))
            fixture.runNextTick()
            assertFreshFallback(fixture, order, GameMode.SURVIVAL)
        }
    }

    @Test
    fun failedRollbackKeepsTheJournalAndQuarantines() {
        withPendingFallback { fixture, order ->
            val prepared = fixture.records.saved
            fixture.die()
            fixture.records.failWrites = true
            fixture.respawn()
            fixture.runNextTick()

            assertEquals(listOf(GameMode.SURVIVAL, GameMode.SURVIVAL, GameMode.SPECTATOR), order.requests)
            assertTrue(fixture.records.quarantined)
            assertEquals(prepared, fixture.records.saved)
            assertFalse(fixture.state().ready)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    private fun withPendingFallback(
        nested: GameMode = GameMode.SURVIVAL,
        scenario: (ModeFixture, NestedSwitch) -> Unit,
    ) {
        ModeFixture(GameMode.CREATIVE, joinImmediately = false).runCase { fixture ->
            fixture.restrictCreativeInCurrentWorld()
            fixture.registerDeathListener()
            val order = NestedSwitch(nested)
            fixture.events.register(order)
            fixture.actor.rejoin()
            assertPending(fixture, order, nested)
            fixture.denied += PlayerMode.SURVIVAL
            scenario(fixture, order)
        }
    }

    private fun assertPending(
        fixture: ModeFixture,
        order: NestedSwitch,
        nested: GameMode,
    ) {
        assertEquals(listOf(GameMode.SURVIVAL, nested), order.requests)
        val pending = checkNotNull(fixture.records.saved?.transition)
        assertEquals(ProfileTransition.Phase.PREPARED, pending.phase)
        assertEquals(PlayerMode.CREATIVE, pending.source)
        assertEquals(nested.playerMode(), pending.target)
        assertEquals(INITIAL_EXPERIENCE, pending.sourceSnapshot.totalExperience)
        assertEquals(GameMode.CREATIVE, fixture.actor.mode)
        assertFalse(fixture.state().ready)
    }

    private fun assertRolledBack(
        fixture: ModeFixture,
        order: NestedSwitch,
    ) {
        val state = fixture.state()
        val journal = fixture.records.saved?.transition
        val actor = fixture.actor
        val detail = "mode=${actor.mode} xp=${actor.experience} journal=${journal?.phase} ready=${state.ready}"
        assertEquals(listOf(GameMode.SURVIVAL, GameMode.SURVIVAL), order.requests, detail)
        assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), state)
        assertNull(journal)
        assertEquals(INITIAL_EXPERIENCE, fixture.actor.experience)
        assertEquals(0, fixture.actor.inventoryWrites)
        assertTrue(fixture.actor.kicks.isEmpty())
    }

    private fun assertFreshFallback(
        fixture: ModeFixture,
        order: NestedSwitch,
        nested: GameMode,
    ) {
        assertEquals(listOf(GameMode.SURVIVAL, nested, GameMode.SURVIVAL), order.requests)
        val pending = checkNotNull(fixture.records.saved?.transition)
        assertEquals(PlayerMode.SURVIVAL, pending.target)
        fixture.runNextTick()
        assertEquals(ProfileState.admitted(PlayerMode.SURVIVAL), fixture.state())
        val saved = checkNotNull(fixture.records.saved)
        assertNull(saved.transition)
        assertEquals(INITIAL_EXPERIENCE, saved.inactive.getValue(PlayerMode.CREATIVE).totalExperience)
        assertEquals(1, fixture.actor.inventoryWrites)
        assertFalse(fixture.hasScheduledTransition())
    }
}
