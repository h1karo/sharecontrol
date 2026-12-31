// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.restrictions.interaction

import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionDefault
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionSender
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.context.WorldId
import ru.h1karo.sharecontrol.core.profiles.ProfileState

enum class ProductionAction {
    ITEM,
    BUCKET,
    FERTILIZE,
    SPAWN,
    FISH,
    SHEAR,
    FEED,
    EQUIPMENT,
    FRAME,
    INTERACT,
    DAMAGE,
    PROJECTILE,
    ;

    val permission =
        ActionPermission(
            "sharecontrol.production.${name.lowercase()}",
            PermissionDefault.EVERYONE,
            setOf(PermissionSender.PLAYER),
        )
}

enum class ProductionDecision {
    ALLOW,
    UNAVAILABLE,
    NO_PERMISSION,
    UNSAFE_SOURCE,
    PROTECTED,
    NO_REWARDS,
}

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
            !state.usableProfile || state.pendingOrQuarantined -> false
            state.activeMode != mode || mode == PlayerMode.SPECTATOR -> false
            else -> mode != PlayerMode.CREATIVE || admitsCreative
        }
}

/** A null mode means that the actor or a usable, matching profile could not be established. */
fun directProduction(
    readyMode: PlayerMode?,
    admitsCreative: Boolean,
    permission: ActionAccessResult,
): ProductionDecision =
    when {
        readyMode == null || readyMode == PlayerMode.SPECTATOR -> ProductionDecision.UNAVAILABLE
        readyMode == PlayerMode.CREATIVE && !admitsCreative -> ProductionDecision.UNAVAILABLE
        permission != ActionAccessResult.Allowed -> ProductionDecision.NO_PERMISSION
        readyMode == PlayerMode.CREATIVE -> ProductionDecision.UNSAFE_SOURCE
        else -> ProductionDecision.ALLOW
    }

/** Only a reviewed placement may proceed to the block feature for its final permission, mark and settlement. */
fun BlockRules.reviewedPlacement(key: String) = evaluateCreativeMaterial(key) == CreativeMaterialEligibility.Allowed

/** Dismantling a marked block without rewards never grants a right to extract a machine output. */
fun BlockRules.machineProduction(origin: BlockMarkReadResult): ProductionDecision =
    when (origin) {
        BlockMarkReadResult.Unmarked -> ProductionDecision.ALLOW
        BlockMarkReadResult.Unavailable, is BlockMarkReadResult.MaterialMismatch -> ProductionDecision.UNAVAILABLE
        is BlockMarkReadResult.Marked -> markedOutput()
    }

private fun BlockRules.markedOutput(): ProductionDecision =
    when (markedBlockBreak) {
        MarkedBlockBreakPolicy.PROTECT -> ProductionDecision.PROTECTED
        MarkedBlockBreakPolicy.DISMANTLE_WITHOUT_REWARDS -> ProductionDecision.NO_REWARDS
    }
