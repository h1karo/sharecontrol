// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.restrictions.interaction

import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.context.WorldId
import ru.h1karo.sharecontrol.core.profiles.ProfileState

/** Capture only an admitted session. Repeating this after permission resolution detects a changed world or mode. */
data class Producer(
    val mode: PlayerMode,
    val world: WorldId,
) {
    fun ready(
        state: ProfileState,
        admitsCreative: Boolean,
    ): Boolean =
        when {
            !state.readyFor(mode) || mode == PlayerMode.SPECTATOR -> false
            else -> mode != PlayerMode.CREATIVE || admitsCreative
        }
}
