// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.restrictions.interaction

import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.context.PlayerMode

object DirectProduction {
    sealed interface Decision {
        data object Allow : Decision

        sealed interface Refusal : Decision {
            val denial: ActionAccessResult.Denied?
                get() = null

            data class Unavailable(
                override val denial: ActionAccessResult.Denied? = null,
            ) : Refusal

            data object UnsafeSource : Refusal

            data class NoPermission(
                override val denial: ActionAccessResult.Denied,
            ) : Refusal
        }
    }

    /** A null mode means that the actor or a usable, matching profile could not be established. */
    fun decide(
        readyMode: PlayerMode?,
        admitsCreative: Boolean,
        permission: ActionAccessResult,
    ): Decision =
        when {
            readyMode == null || readyMode == PlayerMode.SPECTATOR -> unavailable(permission)
            readyMode == PlayerMode.CREATIVE && !admitsCreative -> unavailable(permission)
            permission is ActionAccessResult.Denied -> Decision.Refusal.NoPermission(permission)
            readyMode == PlayerMode.CREATIVE -> Decision.Refusal.UnsafeSource
            else -> Decision.Allow
        }

    private fun unavailable(permission: ActionAccessResult): Decision.Refusal.Unavailable =
        Decision.Refusal.Unavailable(permission as? ActionAccessResult.Denied)
}
