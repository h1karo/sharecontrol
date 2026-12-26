// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import com.google.inject.Inject
import com.google.inject.Singleton
import org.bukkit.entity.Player
import java.util.Collections
import java.util.IdentityHashMap

/** Prevents a profile snapshot while Paper is still applying a synchronous inventory debit. */
@Singleton
internal class ProfileInventoryUses
    @Inject
    constructor() {
        private val players = Collections.newSetFromMap(IdentityHashMap<Player, Boolean>())

        fun begin(player: Player) {
            players += player
        }

        fun end(player: Player) {
            players -= player
        }

        operator fun contains(player: Player): Boolean = player in players
    }
