// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import com.google.inject.Inject
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfileMode
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.context.playerMode

internal class ProfileActionGuard
    @Inject
    constructor(
        private val profiles: ProfileAccess,
        private val settings: PluginSettings,
    ) {
        fun blocks(player: Player): Boolean {
            val state = profiles.state(player.uniqueId)
            return state.pendingOrQuarantined || settings.restrictsCreative(player)
        }

        fun readyMode(player: Player): ProfileMode? {
            val state = profiles.state(player.uniqueId)
            val actual = player.gameMode.playerMode()
            if (!state.usableProfile || state.pendingOrQuarantined || state.activeMode != actual) {
                return null
            }

            return actual.takeIf { !settings.restrictsCreative(player) && it != ProfileMode.SPECTATOR }
        }

        fun veto(
            player: Player?,
            event: Cancellable,
        ) {
            if (player != null && blocks(player)) {
                event.isCancelled = true
            }
        }
    }
