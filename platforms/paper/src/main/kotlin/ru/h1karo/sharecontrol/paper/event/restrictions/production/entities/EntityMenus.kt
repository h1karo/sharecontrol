// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production.entities

import org.bukkit.entity.AbstractHorse
import org.bukkit.entity.AbstractNautilus
import org.bukkit.entity.AbstractVillager
import org.bukkit.entity.Boat
import org.bukkit.entity.Camel
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.inventory.InventoryHolder

internal fun Entity.offersMenu(sneaking: Boolean): Boolean =
    when (this) {
        is AbstractVillager -> isAdult
        is Player -> true
        is Boat -> offersStorage(sneaking)
        is Camel -> isAdult && sneaking
        is AbstractHorse -> canOpenEquipment() && sneaking
        is AbstractNautilus -> isAdult && isTamed && sneaking
        else -> false
    }

private fun AbstractHorse.canOpenEquipment(): Boolean = isAdult && isTamed && passengers.isEmpty()

private fun Boat.offersStorage(sneaking: Boolean): Boolean = this is InventoryHolder && skipsBoarding(sneaking)

private fun Boat.skipsBoarding(sneaking: Boolean): Boolean = sneaking || passengers.isNotEmpty() || isUnderWater
