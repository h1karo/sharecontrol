// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.context

import org.bukkit.GameMode
import ru.h1karo.sharecontrol.core.context.PlayerMode

internal fun GameMode.playerMode(): PlayerMode =
    when (this) {
        GameMode.SURVIVAL -> PlayerMode.SURVIVAL
        GameMode.CREATIVE -> PlayerMode.CREATIVE
        GameMode.ADVENTURE -> PlayerMode.ADVENTURE
        GameMode.SPECTATOR -> PlayerMode.SPECTATOR
    }
