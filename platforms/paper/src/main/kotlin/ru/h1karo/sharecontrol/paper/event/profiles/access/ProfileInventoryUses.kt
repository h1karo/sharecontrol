// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.access

import com.destroystokyo.paper.event.server.ServerTickEndEvent
import com.google.inject.Inject
import com.google.inject.Singleton
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import java.util.Collections
import java.util.IdentityHashMap

/** Block and production actions prevent profile switches until the start of tick end. */
@Singleton
internal class ProfileInventoryUses
    @Inject
    constructor() : Listener {
        private val players = Collections.newSetFromMap(IdentityHashMap<Player, Boolean>())
        private val conflicts = Collections.newSetFromMap(IdentityHashMap<Player, Boolean>())

        fun reservePlacementUntilTickEnd(player: Player) {
            conflicts.remove(player)
            reserveUntilTickEnd(player)
        }

        fun recordSwitchConflictIfReserved(player: Player): Boolean {
            if (player !in this) {
                return false
            }

            conflicts += player
            return true
        }

        fun placementConflicted(player: Player): Boolean = player in conflicts

        fun reserveUntilTickEnd(player: Player) {
            players += player
        }

        operator fun contains(player: Player): Boolean = player in players

        @EventHandler(priority = EventPriority.LOWEST)
        @Suppress("UNUSED_PARAMETER")
        fun onTickEnd(event: ServerTickEndEvent) {
            clear()
        }

        fun clear() {
            conflicts.clear()
            players.clear()
        }
    }
