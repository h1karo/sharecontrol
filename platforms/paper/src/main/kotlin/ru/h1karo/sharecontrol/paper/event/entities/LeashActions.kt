// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.entities

import com.google.inject.Inject
import org.bukkit.Material
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.PlayerLeashEntityEvent
import org.bukkit.event.player.PlayerUnleashEntityEvent
import ru.h1karo.sharecontrol.core.restrictions.interaction.ProductionAction
import ru.h1karo.sharecontrol.paper.event.restrictions.ProductionGuard

internal class LeashActions
    @Inject
    constructor(
        private val guard: ProductionGuard,
    ) : Listener {
        // A secondary interaction can move another entity's leash even with an empty hand.
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun attach(event: PlayerLeashEntityEvent) = guard.check(event.player, ProductionAction.INTERACT, event)

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        fun detach(event: PlayerUnleashEntityEvent) {
            val item = event.hand?.let { event.player.inventory.getItem(it) }
            val action = if (item?.type == Material.SHEARS) ProductionAction.SHEAR else ProductionAction.INTERACT
            guard.check(event.player, action, event)
        }
    }
