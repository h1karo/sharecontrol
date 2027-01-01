// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production.entities

import org.bukkit.entity.Boat
import org.bukkit.entity.Camel
import org.bukkit.entity.ChestBoat
import org.bukkit.entity.Horse
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.paper.testing.proxy

internal class EntityMenusTest {
    @Test
    fun onlyEligibleMountsConsultPassengers() {
        val wild =
            proxy(Horse::class.java) {
                when (it) {
                    "isAdult" -> true
                    "isTamed" -> false
                    else -> error(it)
                }
            }
        assertFalse(wild.offersMenu(sneaking = true))

        val camel =
            proxy(Camel::class.java) {
                check(it == "isAdult")
                true
            }
        assertTrue(camel.offersMenu(sneaking = true))
        assertFalse(camel.offersMenu(sneaking = false))

        val horse =
            proxy(Horse::class.java) {
                when (it) {
                    "isAdult", "isTamed" -> true
                    "getPassengers" -> listOf(camel)
                    else -> error(it)
                }
            }
        assertFalse(horse.offersMenu(sneaking = true))
    }

    @Test
    fun storageIsCheckedBeforeBoardingAndSneakingSkipsTheSeatCheck() {
        val boat = proxy(Boat::class.java)
        assertFalse(boat.offersMenu(sneaking = true))

        val chest = proxy(ChestBoat::class.java)
        assertTrue(chest.offersMenu(sneaking = true))

        val occupied =
            proxy(ChestBoat::class.java) {
                check(it == "getPassengers")
                listOf(boat)
            }
        assertTrue(occupied.offersMenu(sneaking = false))
    }
}
