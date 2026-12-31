// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles.access

import org.bukkit.GameMode
import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.paper.config.PluginSettings

internal fun PluginSettings.restrictsCreative(player: Player): Boolean =
    player.gameMode == GameMode.CREATIVE && !current.worlds.admitsCreative(player.world.name)
