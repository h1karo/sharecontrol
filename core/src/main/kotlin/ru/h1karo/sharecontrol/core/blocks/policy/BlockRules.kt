// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.policy

import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility.CreativeMaterialDenialReason
import java.util.Collections

/** Immutable block rules shared by feature decisions and their Paper adapters. */
class BlockRules private constructor(
    val markedBlockBreak: MarkedBlockBreakPolicy,
    creativeMaterials: Set<CreativeBlockMaterial>,
) {
    /** How a Survival break of a block marked as Creative-built is handled. */
    enum class MarkedBlockBreakPolicy {
        PROTECT,
        DISMANTLE_WITHOUT_REWARDS,
    }

    val creativeMaterials: Set<CreativeBlockMaterial> =
        Collections.unmodifiableSet(creativeMaterials.toSet())

    /** Checks a key against reviewed materials and this world's configured subset. */
    fun evaluateCreativeMaterial(materialKey: String): CreativeMaterialEligibility {
        val material =
            CreativeBlockMaterial.findByKey(materialKey)
                ?: return CreativeMaterialEligibility.Denied(CreativeMaterialDenialReason.UNVERIFIED_MATERIAL)

        return if (material in creativeMaterials) {
            CreativeMaterialEligibility.Allowed
        } else {
            CreativeMaterialEligibility.Denied(CreativeMaterialDenialReason.NOT_CONFIGURED)
        }
    }

    /** Single-position edits require both placement eligibility and independent block state. */
    fun allowsSinglePositionMark(materialKey: String): Boolean {
        val eligible = evaluateCreativeMaterial(materialKey) == CreativeMaterialEligibility.Allowed
        return eligible && !CreativeBlockMaterial.isMultipart(materialKey)
    }

    companion object {
        fun of(
            markedBlockBreak: MarkedBlockBreakPolicy,
            creativeMaterials: Set<CreativeBlockMaterial>,
        ): BlockRules = BlockRules(markedBlockBreak, creativeMaterials)

        fun protected(): BlockRules = BlockRules(MarkedBlockBreakPolicy.PROTECT, emptySet())
    }
}
