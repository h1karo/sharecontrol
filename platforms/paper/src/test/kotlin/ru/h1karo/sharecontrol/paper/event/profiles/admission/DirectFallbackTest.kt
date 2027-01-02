// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import org.bukkit.GameMode
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.profiles.ProfileTransition
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModePlayer.Companion.INITIAL_EXPERIENCE
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModePlayer.Companion.INITIAL_SLOT

internal class DirectFallbackTest {
    @Test
    fun protectedRespawnBeforeTickHonorsTheVeto() {
        withVeto { fixture, order ->
            fixture.die()
            fixture.respawn()
            assertRollback(fixture, order)
            fixture.runNextTick()
            assertRollback(fixture, order)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun protectedRespawnAfterTickHonorsTheVeto() {
        withVeto { fixture, order ->
            fixture.die()
            fixture.runNextTick()
            assertPrepared(fixture)
            fixture.respawn()
            assertRollback(fixture, order)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun independentRespawnAfterLivingRollbackChecksTheWorldAgain() {
        withVeto { fixture, order ->
            fixture.runNextTick()
            assertRollback(fixture, order)
            fixture.die()
            fixture.respawn()
            assertEquals(listOf(GameMode.SURVIVAL, GameMode.SURVIVAL), order.requests)
            fixture.runNextTick()
            assertEquals(ProfileState.admitted(PlayerMode.SURVIVAL), fixture.state())
            assertEquals(1, fixture.actor.inventoryWrites)
            assertNull(fixture.records.saved?.transition)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    @Test
    fun oldTickCannotRepeatTheReturnVisitCheck() {
        withVeto { fixture, order ->
            val original = fixture.player.world
            fixture.die()
            fixture.actor.enterOrdinaryWorld()
            fixture.actor.enterWorld(original)
            val retry = NestedSwitch(GameMode.SURVIVAL, vetoNested = false)
            fixture.events.register(retry)
            fixture.respawn()
            assertEquals(listOf(GameMode.SURVIVAL, GameMode.SURVIVAL), retry.requests)
            val writes = fixture.records.writes
            fixture.runNextTick()
            assertEquals(List(3) { GameMode.SURVIVAL }, order.requests)
            assertEquals(writes, fixture.records.writes)
            assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), fixture.state())
            assertNull(fixture.records.saved?.transition)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    private fun withVeto(scenario: (ModeFixture, LateVeto) -> Unit) {
        ModeFixture(GameMode.CREATIVE, deniedMode = PlayerMode.SURVIVAL).runCase { fixture ->
            fixture.registerDeathListener()
            val order = LateVeto()
            fixture.events.register(order)
            fixture.actor.enterRestrictedWorld()
            assertEquals(listOf(GameMode.SURVIVAL), order.requests)
            assertPrepared(fixture)
            scenario(fixture, order)
        }
    }

    private fun assertPrepared(fixture: ModeFixture) {
        val journal = checkNotNull(fixture.records.saved?.transition)
        assertEquals(ProfileTransition.Phase.PREPARED, journal.phase)
        assertEquals(PlayerMode.CREATIVE, journal.source)
        assertEquals(PlayerMode.SURVIVAL, journal.target)
        assertEquals(INITIAL_EXPERIENCE, journal.sourceSnapshot.totalExperience)
        assertEquals(GameMode.CREATIVE, fixture.actor.mode)
        assertFalse(fixture.state().ready)
    }

    private fun assertRollback(
        fixture: ModeFixture,
        order: LateVeto,
    ) {
        val actor = fixture.actor
        val state = fixture.state()
        val journal = fixture.records.saved?.transition
        val detail = "mode=${actor.mode} xp=${actor.experience} slot=${actor.slot} writes=${actor.inventoryWrites}"
        val result = "$detail journal=${journal?.phase} ready=${state.ready}"
        assertEquals(listOf(GameMode.SURVIVAL), order.requests, result)
        assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), state)
        assertNull(journal)
        assertEquals(INITIAL_SLOT, actor.slot)
        assertEquals(INITIAL_EXPERIENCE, actor.experience)
        assertEquals(0, actor.inventoryWrites)
    }

    private class LateVeto : Listener {
        val requests = mutableListOf<GameMode>()

        @EventHandler(priority = EventPriority.HIGHEST)
        fun veto(event: PlayerGameModeChangeEvent) {
            requests += event.newGameMode
            if (requests.size == 1) {
                event.isCancelled = true
            }
        }
    }
}
