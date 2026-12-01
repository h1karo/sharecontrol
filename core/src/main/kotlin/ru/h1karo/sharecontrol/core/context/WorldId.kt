// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.context

import java.util.UUID

/** Stable identity for a world, suitable for persisted keys across world renames. */
@JvmInline
value class WorldId(
    val value: UUID,
) {
    companion object {
        fun parse(value: String): WorldId = WorldId(UUID.fromString(value))
    }
}

/** Game modes that Paper features may need to distinguish at a platform boundary. */
enum class PlayerMode {
    SURVIVAL,
    CREATIVE,
    ADVENTURE,
    SPECTATOR,
}
