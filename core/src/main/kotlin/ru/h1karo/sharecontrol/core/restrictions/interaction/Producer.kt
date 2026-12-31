// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.restrictions.interaction

import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility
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
}

/** A null mode means that the actor or a usable, matching profile could not be established. */
fun directProduction(
    readyMode: PlayerMode?,
    admitsCreative: Boolean,
    permission: ActionAccessResult,
): Producer.Decision =
    when {
        readyMode == null || readyMode == PlayerMode.SPECTATOR -> unavailable(permission)
        readyMode == PlayerMode.CREATIVE && !admitsCreative -> unavailable(permission)
        permission is ActionAccessResult.Denied -> Producer.Decision.Refusal.NoPermission(permission)
        readyMode == PlayerMode.CREATIVE -> Producer.Decision.Refusal.UnsafeSource
        else -> Producer.Decision.Allow
    }

private fun unavailable(permission: ActionAccessResult): Producer.Decision.Refusal.Unavailable =
    Producer.Decision.Refusal.Unavailable(permission as? ActionAccessResult.Denied)

/** Only a reviewed placement may proceed to the block feature for its final permission, mark and settlement. */
fun BlockRules.reviewedPlacement(key: String) = evaluateCreativeMaterial(key) == CreativeMaterialEligibility.Allowed
