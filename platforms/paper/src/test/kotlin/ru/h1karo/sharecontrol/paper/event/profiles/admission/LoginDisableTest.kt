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
import ru.h1karo.sharecontrol.core.profiles.ProfileTransition

internal class LoginDisableTest {
    @Test
    fun personalFallbackRetainsPreparedSourceAfterMonitor() = checkPersonal(veto = false)

    @Test
    fun vetoBeforeDisableDoesNotRetireTheJournal() = checkPersonal(veto = true)

    private fun checkPersonal(veto: Boolean) {
        ModeFixture(GameMode.CREATIVE, PlayerMode.CREATIVE, joinImmediately = false).runCase { fixture ->
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.MONITOR)
                    fun stop(event: PlayerGameModeChangeEvent) {
                        assertFalse(event.isCancelled)
                        event.isCancelled = veto
                        fixture.disable()
                        assertTrue(event.isCancelled)
                        fixture.records.beforeWrite = { error("Journal changed after disable") }
                    }
                },
            )
            fixture.actor.rejoin()

            assertPreparedSource(fixture)
        }
    }

    @Test
    fun disabledAssignmentStopsBeforePersonalFallback() {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
            fixture.actor.disconnect()
            fixture.denied += PlayerMode.CREATIVE
            assertFalse(fixture.actor.changeMode(GameMode.SURVIVAL, Cause.DEFAULT_GAMEMODE))
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.HIGHEST)
                    fun stop(event: PlayerGameModeChangeEvent) {
                        assertFalse(event.isCancelled)
                        fixture.disable()
                    }
                },
            )
            fixture.actor.rejoin()

            assertPreparedSource(fixture)
        }
    }

    @Test
    fun disableDuringItemCleanupPreventsTheWorldSetter() = checkWorldRequest(false) { it.disable() }

    @Test
    fun detachingDuringItemCleanupInvalidatesTheWorldLogin() = checkWorldRequest(false) { it.continuations.detach() }

    @Test
    fun deathDuringItemCleanupDefersTheWorldLogin() = checkWorldRequest(false) { it.actor.dead = true }

    @Test
    fun leavingDuringCleanupSkipsSurvival() = checkWorldRequest(false) { it.actor.enterOrdinaryWorld() }

    @Test
    fun currentLoginStillRequestsSurvivalAfterItemCleanup() = checkWorldRequest(true) {}

    private fun checkWorldRequest(
        expectRequest: Boolean,
        finishUse: (ModeFixture) -> Unit,
    ) {
        ModeFixture(GameMode.CREATIVE, initialWorld = "restricted", joinImmediately = false).runCase { fixture ->
            val requests = mutableListOf<GameMode>()
            fixture.actor.activeItem = true
            fixture.actor.onUseFinished = { finishUse(fixture) }
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.LOWEST)
                    fun observe(event: PlayerGameModeChangeEvent) {
                        requests += event.newGameMode
                    }
                },
            )
            fixture.actor.rejoin()

            assertFalse(fixture.actor.activeItem)
            assertEquals(if (expectRequest) listOf(GameMode.SURVIVAL) else emptyList(), requests)
            assertEquals(if (expectRequest) GameMode.SURVIVAL else GameMode.CREATIVE, fixture.actor.mode)
            assertNull(fixture.records.saved?.transition)
            assertTrue(fixture.actor.replies.isEmpty())
        }
    }

    @Test
    fun disableOnFirstWorldRequestAfterNestedVeto() = checkResumedWorld(death = false, disable = true)

    @Test
    fun firstWorldRequestAfterNestedVetoCompletesAtDispatch() = checkResumedWorld(death = false, disable = false)

    @Test
    fun disableOnFirstWorldRequestAfterRespawn() = checkResumedWorld(death = true, disable = true)

    @Test
    fun firstWorldRequestAfterRespawnCompletesAtDispatch() = checkResumedWorld(death = true, disable = false)

    private fun checkResumedWorld(
        death: Boolean,
        disable: Boolean,
    ) {
        ModeFixture(GameMode.CREATIVE, initialWorld = "restricted", joinImmediately = false).runCase { fixture ->
            val listener = ResumedWorld(fixture, disable)
            fixture.events.register(listener)
            fixture.actor.activeItem = true
            fixture.actor.onUseFinished = {
                if (death) {
                    fixture.actor.dead = true
                } else {
                    fixture.player.gameMode = GameMode.ADVENTURE
                }
            }
            fixture.actor.rejoin()

            assertTrue(fixture.actor.replies.isEmpty())
            if (death) {
                assertTrue(listener.requests.isEmpty())
                fixture.actor.protectExperience()
                fixture.resetOnRespawn()
                fixture.postDeathRespawn()
            } else {
                assertEquals(listOf(GameMode.ADVENTURE), listener.requests)
                val pending = checkNotNull(fixture.records.saved?.transition)
                assertEquals(PlayerMode.ADVENTURE, pending.target)
                fixture.runNextTick()
            }

            assertEquals(1, listener.requests.count { it == GameMode.SURVIVAL })
            if (disable) {
                assertPreparedSource(fixture)
            } else {
                assertEquals(GameMode.SURVIVAL, fixture.actor.mode)
                assertEquals(1, fixture.actor.inventoryWrites)
                assertNull(fixture.records.saved?.transition)
                assertFalse(fixture.hasScheduledTransition())
            }
        }
    }

    private class ResumedWorld(
        private val fixture: ModeFixture,
        private val disable: Boolean,
    ) : Listener {
        val requests = mutableListOf<GameMode>()

        @EventHandler(priority = EventPriority.MONITOR)
        fun observe(event: PlayerGameModeChangeEvent) {
            requests += event.newGameMode
            assertFalse(event.isCancelled)
            if (event.newGameMode == GameMode.ADVENTURE) {
                event.isCancelled = true
            } else if (disable) {
                fixture.disable()
            }
        }
    }

    @Test
    fun disableDuringItemCleanupAfterPreparationLeavesTheCheckpoint() {
        ModeFixture(GameMode.CREATIVE, PlayerMode.CREATIVE, joinImmediately = false).runCase { fixture ->
            fixture.actor.activeItem = true
            fixture.actor.onUseFinished = {
                val checkpoint = checkNotNull(fixture.records.saved?.transition)
                assertEquals(ProfileTransition.Phase.PREPARED, checkpoint.phase)
                fixture.disable()
            }
            fixture.actor.rejoin()

            assertFalse(fixture.enabled)
            assertPreparedSource(fixture)
        }
    }

    @Test
    fun disabledQuarantineRetainsMarkerWithoutRequestingSpectator() = checkQuarantine(disable = true)

    @Test
    fun activeQuarantineStillRequestsSpectator() = checkQuarantine(disable = false)

    private fun checkQuarantine(disable: Boolean) {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
            fixture.actor.disconnect()
            val exhausted = checkNotNull(fixture.records.saved).copy(generation = Long.MAX_VALUE)
            assertTrue(exhausted.isValid())
            fixture.records.write(fixture.player.uniqueId, exhausted)
            fixture.denied += PlayerMode.CREATIVE
            fixture.actor.activeItem = true
            fixture.actor.onUseFinished = {
                assertTrue(fixture.records.quarantined)
                if (disable) {
                    fixture.disable()
                }
            }
            val requests = mutableListOf<GameMode>()
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.LOWEST)
                    fun observe(event: PlayerGameModeChangeEvent) {
                        requests += event.newGameMode
                    }
                },
            )
            fixture.actor.rejoin()

            val expected = if (disable) listOf(GameMode.SURVIVAL) else listOf(GameMode.SURVIVAL, GameMode.SPECTATOR)
            assertEquals(expected, requests)
            assertEquals(if (disable) GameMode.CREATIVE else GameMode.SPECTATOR, fixture.actor.mode)
            assertTrue(fixture.records.quarantined)
            assertEquals(exhausted, fixture.records.saved)
        }
    }

    @Test
    fun detachedWorldLoginSettlesItsVetoWithoutAStaleNotice() {
        ModeFixture(GameMode.CREATIVE, initialWorld = "restricted", joinImmediately = false).runCase { fixture ->
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.MONITOR)
                    fun veto(event: PlayerGameModeChangeEvent) {
                        val pending = checkNotNull(fixture.records.saved?.transition)
                        assertEquals(PlayerMode.SURVIVAL, pending.target)
                        event.isCancelled = true
                        fixture.continuations.detach()
                    }
                },
            )
            fixture.actor.rejoin()

            assertNull(fixture.records.saved?.transition)
            assertEquals(GameMode.CREATIVE, fixture.actor.mode)
            assertTrue(fixture.actor.replies.isEmpty())
        }
    }

    @Test
    fun worldRetryCannotSendANoticeOrRecoverAfterDisable() {
        ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL, initialWorld = "restricted", joinImmediately = false)
            .runCase { fixture ->
                fixture.inventoryUses.reserveUntilTickEnd(fixture.player)
                fixture.actor.rejoin()
                fixture.inventoryUses.clear()
                fixture.events.register(
                    object : Listener {
                        @EventHandler(priority = EventPriority.MONITOR)
                        fun stop(event: PlayerGameModeChangeEvent) {
                            assertFalse(event.isCancelled)
                            fixture.disable()
                        }
                    },
                )
                fixture.runNextTick()

                assertPreparedSource(fixture)
            }
    }

    private fun assertPreparedSource(fixture: ModeFixture) {
        val journal = checkNotNull(fixture.records.saved?.transition)
        assertEquals(ProfileTransition.Phase.PREPARED, journal.phase)
        assertEquals(PlayerMode.SURVIVAL, journal.target)
        assertEquals(GameMode.CREATIVE, fixture.actor.mode)
        assertEquals(ModePlayer.INITIAL_EXPERIENCE, fixture.actor.experience)
        assertEquals(0, fixture.actor.inventoryWrites)
        assertTrue(fixture.actor.kicks.isEmpty())
        assertTrue(fixture.actor.replies.isEmpty())
        assertTrue(fixture.recoveries.isEmpty())
        assertFalse(fixture.hasScheduledTransition())
    }

    @Test
    fun disableBeforePreparationCancelsOuterAndReentrantLoginsOnly() {
        ModeFixture(GameMode.CREATIVE, PlayerMode.CREATIVE, joinImmediately = false).runCase { fixture ->
            val other = fixture.addPlayer(GameMode.CREATIVE)
            val events = mutableListOf<PlayerGameModeChangeEvent>()
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.HIGH)
                    fun nest(event: PlayerGameModeChangeEvent) {
                        events += event
                        when (events.size) {
                            1 -> fixture.actor.rejoin()
                            2 -> other.rejoin()
                            3 -> other.player.gameMode = GameMode.SURVIVAL
                            4 -> stopDuringUnrelatedRequest(event)
                        }
                    }

                    private fun stopDuringUnrelatedRequest(event: PlayerGameModeChangeEvent) {
                        fixture.disable()
                        assertTrue(events.take(3).all { it.isCancelled })
                        assertFalse(event.isCancelled)
                        event.isCancelled = true
                    }
                },
            )
            fixture.actor.rejoin()

            assertEquals(listOf(fixture.player, fixture.player, other.player, other.player), events.map { it.player })
            assertNull(fixture.records.saved?.transition)
            assertEquals(GameMode.CREATIVE, fixture.actor.mode)
            assertEquals(GameMode.CREATIVE, other.mode)
        }
    }

    @Test
    fun ordinaryWorldChangeIsNotALoginRequest() {
        ModeFixture(GameMode.CREATIVE).runCase { fixture ->
            fixture.events.register(
                object : Listener {
                    @EventHandler(priority = EventPriority.MONITOR)
                    fun stop(event: PlayerGameModeChangeEvent) {
                        fixture.disable()
                        assertFalse(event.isCancelled)
                    }
                },
            )
            fixture.actor.enterRestrictedWorld()

            assertEquals(GameMode.SURVIVAL, fixture.actor.mode)
        }
    }
}
