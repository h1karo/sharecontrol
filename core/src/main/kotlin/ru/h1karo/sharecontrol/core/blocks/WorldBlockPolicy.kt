// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks

import java.util.Collections

/** How a Survival break of a block marked as Creative-built is handled. */
enum class MarkedBlockBreakPolicy {
    PROTECT,
    DISMANTLE_WITHOUT_REWARDS,
}

/** Materials whose ordinary building-block behavior has been reviewed for Creative admission. */
enum class CreativeBlockMaterial(
    val key: String,
    val multipart: Boolean = false,
) {
    STONE("stone"),
    COBBLESTONE("cobblestone"),
    OAK_PLANKS("oak_planks"),
    BRICKS("bricks"),
    GLASS("glass"),
    SMOOTH_STONE("smooth_stone"),
    DIAMOND_ORE("diamond_ore"),
    WHITE_BED("white_bed", multipart = true),
    ;

    companion object {
        private val byKey = entries.associateBy(CreativeBlockMaterial::key)

        fun fromKey(key: String): CreativeBlockMaterial? = byKey[key]
    }
}

/** Why a material cannot be admitted as a Creative-origin block. */
enum class CreativeMaterialDenialReason {
    UNVERIFIED_MATERIAL,
    NOT_CONFIGURED,
}

sealed interface CreativeMaterialEligibility {
    data object Allowed : CreativeMaterialEligibility

    data class Denied(
        val reason: CreativeMaterialDenialReason,
    ) : CreativeMaterialEligibility
}

/** Immutable block rules shared by feature decisions and their Paper adapters. */
class BlockRules private constructor(
    val markedBlockBreak: MarkedBlockBreakPolicy,
    creativeMaterials: Set<CreativeBlockMaterial>,
) {
    val creativeMaterials: Set<CreativeBlockMaterial> =
        Collections.unmodifiableSet(creativeMaterials.toSet())

    /** Checks a key against reviewed materials and this world's configured subset. */
    fun evaluateCreativeMaterial(materialKey: String): CreativeMaterialEligibility {
        val material =
            CreativeBlockMaterial.fromKey(materialKey)
                ?: return CreativeMaterialEligibility.Denied(CreativeMaterialDenialReason.UNVERIFIED_MATERIAL)

        return if (material in creativeMaterials) {
            CreativeMaterialEligibility.Allowed
        } else {
            CreativeMaterialEligibility.Denied(CreativeMaterialDenialReason.NOT_CONFIGURED)
        }
    }

    /** Single-position edits require both placement eligibility and independent block state. */
    fun allowsSinglePositionMark(materialKey: String): Boolean =
        evaluateCreativeMaterial(materialKey) == CreativeMaterialEligibility.Allowed &&
            CreativeBlockMaterial.fromKey(materialKey)?.multipart == false

    companion object {
        fun of(
            markedBlockBreak: MarkedBlockBreakPolicy,
            creativeMaterials: Set<CreativeBlockMaterial>,
        ): BlockRules = BlockRules(markedBlockBreak, creativeMaterials)

        fun protected(): BlockRules = BlockRules(MarkedBlockBreakPolicy.PROTECT, emptySet())
    }
}
