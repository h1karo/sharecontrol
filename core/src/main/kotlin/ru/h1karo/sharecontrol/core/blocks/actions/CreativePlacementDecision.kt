// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.actions

import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility
import ru.h1karo.sharecontrol.core.context.PlayerMode

/** Authorize Creative placement before testing the world's material policy. */
object CreativePlacementDecision {
    sealed interface Result {
        data object MarkCreativeBlock : Result

        data object AllowOrdinaryPlacement : Result

        data object AccessDenied : Result

        data class MaterialDenied(
            val denial: CreativeMaterialEligibility.Denied,
        ) : Result
    }

    fun decide(
        mode: PlayerMode,
        rules: BlockRules,
        access: ActionAccessResult,
        materialKey: String,
    ): Result =
        when {
            mode != PlayerMode.CREATIVE -> Result.AllowOrdinaryPlacement
            access != ActionAccessResult.Allowed -> Result.AccessDenied
            else -> decideMaterial(rules.evaluateCreativeMaterial(materialKey))
        }

    private fun decideMaterial(eligibility: CreativeMaterialEligibility): Result =
        when (eligibility) {
            is CreativeMaterialEligibility.Allowed -> Result.MarkCreativeBlock
            is CreativeMaterialEligibility.Denied -> Result.MaterialDenied(eligibility)
        }
}
