// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.restrictions.production

import org.bukkit.entity.Player

internal fun interface ProductionNotice {
    fun send(
        player: Player,
        key: String,
    )
}
