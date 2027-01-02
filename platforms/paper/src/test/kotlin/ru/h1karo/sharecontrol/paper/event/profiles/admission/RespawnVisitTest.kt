// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerRespawnEvent
import org.bukkit.event.player.PlayerRespawnEvent.RespawnReason
import org.bukkit.event.player.PlayerTeleportEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.profiles.ProfileTransition

internal class RespawnVisitTest {
    @Test
    fun returnFromAnUnreportedWorldGetsANewRequest() = checkRespawn(leave = true, vetoReturn = false)

    @Test
    fun vetoOnReturnSurvivesOlderNotificationsAndSettlement() = checkRespawn(leave = true, vetoReturn = true)

    @Test
    fun respawningInPlaceKeepsTheOriginalVeto() = checkRespawn(leave = false, vetoReturn = false)

    private fun checkRespawn(
        leave: Boolean,
        vetoReturn: Boolean,
    ) {
        val fixture = ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL)
        val requests = Requests(vetoReturn)
        val trip = Trip(fixture, requests)
        fixture.events.register(trip)
        fixture.runCase {
            fixture.registerDeathListener()
            fixture.events.register(requests)
            trip.start(leave)
            val expected = if (leave) 2 else 1
            assertEquals(expected, requests.count)
            val saved = fixture.records.saved
            fixture.runNextTick()
            assertEquals(saved, fixture.records.saved)
            if (leave && !vetoReturn) {
                assertEquals(PlayerMode.SURVIVAL, saved?.transition?.target)
                fixture.runNextTick()
                assertEquals(ProfileState.admitted(PlayerMode.SURVIVAL), fixture.state())
                assertEquals(1, fixture.actor.inventoryWrites)
            } else {
                assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), fixture.state())
                assertEquals(ModePlayer.INITIAL_EXPERIENCE, fixture.actor.experience)
                assertEquals(0, fixture.actor.inventoryWrites)
            }

            assertEquals(expected, requests.count)
            assertNull(fixture.records.saved?.transition)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    private class Trip(
        private val fixture: ModeFixture,
        private val requests: Requests,
    ) : Listener {
        private val player = fixture.player
        private val restricted = fixture.actor.createWorld("restricted")
        private val intermediate = fixture.actor.createWorld("ordinary")
        private val other = fixture.actor.createWorld("ordinary")
        private var leave = false

        fun start(leave: Boolean) {
            this.leave = leave
            teleport(intermediate)
        }

        @EventHandler(priority = EventPriority.LOWEST)
        fun redirect(event: PlayerChangedWorldEvent) {
            when (event.player.world.uid) {
                intermediate.uid -> {
                    teleport(restricted)
                    assertEquals(1, requests.count)
                    val pending = checkNotNull(fixture.records.saved?.transition)
                    assertEquals(ProfileTransition.Phase.PREPARED, pending.phase)
                    if (leave) {
                        teleport(other)
                    } else {
                        fixture.die()
                        fixture.respawn()
                    }
                }

                other.uid -> {
                    respawnInRestrictedWorld()
                }
            }
        }

        private fun teleport(destination: World) {
            val from = Location(player.world, 0.0, 64.0, 0.0)
            val to = Location(destination, 0.0, 64.0, 0.0)
            val event = PlayerTeleportEvent(player, from, to, PlayerTeleportEvent.TeleportCause.PLUGIN)
            fixture.events.dispatch(event)
            assertFalse(event.isCancelled)
            fixture.actor.enterWorld(destination)
        }

        private fun respawnInRestrictedWorld() {
            fixture.die()
            val spawn = Location(restricted, 0.0, 64.0, 0.0)
            fixture.events.dispatch(PlayerRespawnEvent(player, spawn, false, false, false, RespawnReason.DEATH))
            fixture.actor.resetOnRespawn()
            fixture.actor.enterWorld(restricted)
            assertEquals(1, requests.count)
            fixture.events.dispatch(PlayerPostRespawnEvent(player, spawn, false, false, false, RespawnReason.DEATH))
            assertEquals(2, requests.count)
        }
    }

    private class Requests(
        private val vetoReturn: Boolean,
    ) : Listener {
        var count = 0

        @EventHandler(priority = EventPriority.LOWEST)
        fun observe(event: PlayerGameModeChangeEvent) {
            assertEquals(GameMode.SURVIVAL, event.newGameMode)
            count++
            if (count == 2 && vetoReturn) {
                event.isCancelled = true
            }
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        fun vetoFirst(event: PlayerGameModeChangeEvent) {
            if (count == 1) {
                event.isCancelled = true
            }
        }
    }
}
