// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission

import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.ProfileState

internal class RedirectOrderTest {
    @Test
    fun returnBeforeTheFirstRedirectUnwindsGetsItsOwnRequest() {
        withRedirects { trip ->
            trip.redirect {
                trip.actor.enterRestrictedWorld()
                val third = trip.player.world
                assertEquals(1, trip.requests)
                trip.redirect { trip.actor.enterWorld(third) }
                trip.actor.enterWorld(trip.home)
            }
            trip.actor.enterWorld(trip.home)
            assertEquals(2, trip.requests)
        }
    }

    @Test
    fun crossingTheFirstWorldAgainOnTheWayToTheThirdKeepsTheVeto() {
        withRedirects { trip ->
            val first = trip.player.world
            trip.redirect {
                trip.redirect { trip.actor.enterRestrictedWorld() }
                trip.actor.enterWorld(first)
            }
            trip.actor.enterWorld(trip.home)
            assertEquals(1, trip.requests)
        }
    }

    @Test
    fun threeEarlyCrossingsBetweenTwoWorldsLeaveOnlyTheFinalArrival() {
        withRedirects { trip ->
            val first = trip.player.world
            trip.restrictHome()
            trip.redirect {
                trip.redirect { trip.actor.enterWorld(trip.home) }
                trip.actor.enterWorld(first)
            }
            trip.actor.enterWorld(trip.home)
            assertEquals(1, trip.requests)
        }
    }

    @Test
    fun observedDepartureIdentifiesASecondReturnBeforeTheOuterChangeArrives() {
        withRedirects { trip ->
            val first = trip.player.world
            trip.teleport(trip.home)
            trip.teleport(first)
            trip.redirect { trip.teleport(first) }
            trip.teleport(trip.home)
            assertEquals(2, trip.requests)
        }
    }

    @Test
    fun notificationsWithTheSameSourcesButNoFurtherDepartureKeepTheVeto() {
        withRedirects { trip ->
            val first = trip.player.world
            trip.redirect {
                trip.redirect {
                    trip.teleport(trip.home)
                    trip.teleport(first)
                }
                trip.teleport(first)
            }
            trip.teleport(trip.home)
            assertEquals(1, trip.requests)
        }
    }

    @Test
    fun cancelledTeleportRevealsTheActualArrivalWithoutStartingTheIntendedVisit() {
        withRedirects { trip ->
            val first = trip.player.world
            trip.restrictHome()
            trip.redirect {
                trip.cancelTeleport(first)
                assertEquals(0, trip.requests)
            }
            trip.teleport(trip.home)
            assertEquals(1, trip.requests)
            trip.cancelTeleport(first)
            assertEquals(1, trip.requests)
        }
    }

    private fun withRedirects(scenario: (Trip) -> Unit) {
        val fixture = ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL)
        val trip = Trip(fixture)
        fixture.events.register(trip)
        fixture.runCase {
            fixture.actor.activeItem = true
            fixture.actor.onUseFinished = { scenario(trip) }
            fixture.actor.enterRestrictedWorld()

            assertEquals(ProfileState.admitted(PlayerMode.CREATIVE), fixture.state())
            assertEquals(trip.requests, fixture.actor.replies.size)
            assertNull(fixture.records.saved?.transition)
            assertFalse(fixture.hasScheduledTransition())
        }
    }

    private class Trip(
        private val fixture: ModeFixture,
    ) : Listener {
        val player = fixture.player
        val actor = fixture.actor
        val home = player.world
        var requests = 0
        private var next: (() -> Unit)? = null

        fun restrictHome() = fixture.restrictCreativeInCurrentWorld()

        fun redirect(action: () -> Unit) {
            next = action
        }

        fun cancelTeleport(destination: World) {
            val event = teleportEvent(destination)
            event.isCancelled = true
            fixture.events.dispatch(event)
        }

        private fun teleportEvent(destination: World): PlayerTeleportEvent {
            val from = Location(player.world, 0.0, 64.0, 0.0)
            val to = Location(destination, 0.0, 64.0, 0.0)
            return PlayerTeleportEvent(player, from, to, PlayerTeleportEvent.TeleportCause.PLUGIN)
        }

        fun teleport(destination: World) {
            val event = teleportEvent(destination)
            fixture.events.dispatch(event)
            assertFalse(event.isCancelled)
            actor.enterWorld(destination)
        }

        @EventHandler(priority = EventPriority.LOWEST)
        fun beforeAdmission(event: PlayerChangedWorldEvent) {
            val action = next
            next = null
            if (event.player === player) {
                action?.invoke()
            }
        }

        @EventHandler(priority = EventPriority.LOWEST)
        fun veto(event: PlayerGameModeChangeEvent) {
            assertEquals(GameMode.SURVIVAL, event.newGameMode)
            requests++
            event.isCancelled = true
        }
    }
}
