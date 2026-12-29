// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.profiles

import java.util.UUID

/** Read-only view for resource mutations on the player event thread. */
fun interface ProfileAccess {
    fun state(playerId: UUID): ProfileState
}
