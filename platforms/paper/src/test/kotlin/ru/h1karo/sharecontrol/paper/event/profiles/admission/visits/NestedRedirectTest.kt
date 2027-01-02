// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.admission.visits

import org.bukkit.GameMode
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModeFixture
import ru.h1karo.sharecontrol.paper.event.profiles.admission.visits.VisitRequests.Veto

internal class NestedRedirectTest {
    @Test
    fun earlyVetoInThirdWorldSurvivesOlderArrival() = redirect(Veto.EARLY)

    @Test
    fun preparedVetoInThirdWorldSurvivesSettlement() = redirect(Veto.PREPARED)

    @Test
    fun thirdWorldCanAdmitSurvival() = redirect(Veto.NONE)

    @Test
    fun twoOlderArrivalsCannotOverrideTheInnermostVeto() = redirect(Veto.EARLY, extraHop = true)

    private fun redirect(
        veto: Veto,
        extraHop: Boolean = false,
    ) {
        val fixture = ModeFixture(GameMode.CREATIVE, PlayerMode.SURVIVAL)
        val home = fixture.player.world
        val order = VisitRequests(veto)
        fixture.events.register(
            object : Listener {
                @EventHandler(priority = EventPriority.LOWEST)
                fun redirectBeforeAdmission(event: PlayerChangedWorldEvent) {
                    if (order.survival > 0) {
                        return
                    }

                    if (event.player.world === home && extraHop) {
                        fixture.actor.enterOrdinaryWorld()
                    } else if (event.player.world.name == "ordinary") {
                        fixture.actor.enterRestrictedWorld()
                        assertEquals(1, order.survival)
                    }
                }
            },
        )
        fixture.runCase {
            fixture.events.register(order)
            fixture.actor.activeItem = true
            fixture.actor.onUseFinished = {
                val first = fixture.player.world.uid
                fixture.actor.enterWorld(home)
                assertNotEquals(first, fixture.player.world.uid)
                assertNotEquals(home.uid, fixture.player.world.uid)
            }
            fixture.actor.enterRestrictedWorld()
            checkSettlement(fixture, order, veto)
        }
    }

    private fun checkSettlement(
        fixture: ModeFixture,
        order: VisitRequests,
        veto: Veto,
    ) {
        assertEquals(1, order.survival)

        if (veto != Veto.EARLY) {
            assertPrepared(fixture, PlayerMode.SURVIVAL)
            fixture.runNextTick()
        }

        assertEquals(1, order.survival)

        if (veto != Veto.NONE) {
            assertCreative(fixture)
            val restricted = fixture.player.world
            fixture.actor.enterOrdinaryWorld()
            fixture.actor.enterWorld(restricted)
            assertEquals(2, order.survival)
            fixture.runNextTick()
        }

        assertSurvival(fixture)
    }
}
