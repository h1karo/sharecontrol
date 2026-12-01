// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks

import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.context.PlayerMode

enum class CreativePlacementDenial {
    ACCESS_DENIED,
    INELIGIBLE_MATERIAL,
}

sealed interface CreativePlacementResult {
    data object MarkCreativeBlock : CreativePlacementResult

    data object AllowOrdinaryPlacement : CreativePlacementResult

    data class Denied(
        val reason: CreativePlacementDenial,
    ) : CreativePlacementResult
}

/** A Creative placement must be both authorized and eligible before it may be accepted. */
object CreativePlacementDecision {
    fun decide(
        mode: PlayerMode,
        rules: BlockRules,
        access: ActionAccessResult,
        materialKey: String,
    ): CreativePlacementResult =
        when {
            mode != PlayerMode.CREATIVE -> {
                CreativePlacementResult.AllowOrdinaryPlacement
            }

            access != ActionAccessResult.Allowed -> {
                CreativePlacementResult.Denied(CreativePlacementDenial.ACCESS_DENIED)
            }

            rules.evaluateCreativeMaterial(materialKey) != CreativeMaterialEligibility.Allowed -> {
                CreativePlacementResult.Denied(CreativePlacementDenial.INELIGIBLE_MATERIAL)
            }

            else -> {
                CreativePlacementResult.MarkCreativeBlock
            }
        }
}

sealed interface BlockBreakResult {
    /** Preserve vanilla behavior and rewards for an established unmarked block. */
    data object Vanilla : BlockBreakResult

    /** Cancel before the world changes because the block is protected or its origin is uncertain. */
    data object Protected : BlockBreakResult

    /** Allow removal while suppressing both item drops and experience. */
    data object DismantleWithoutRewards : BlockBreakResult
}

/**
 * Decides the final break policy from an authoritative mark read. A bypass can permit removal,
 * but never changes the reward-free result for a known marked block.
 */
object BlockBreakDecision {
    fun decide(
        mode: PlayerMode,
        rules: BlockRules,
        mark: BlockMarkReadResult,
        bypass: Boolean,
    ): BlockBreakResult =
        when (mark) {
            BlockMarkReadResult.Unmarked -> BlockBreakResult.Vanilla
            BlockMarkReadResult.Unavailable, is BlockMarkReadResult.MaterialMismatch -> BlockBreakResult.Protected
            is BlockMarkReadResult.Marked -> decideMarkedBreak(mode, rules, bypass)
        }

    private fun decideMarkedBreak(
        mode: PlayerMode,
        rules: BlockRules,
        bypass: Boolean,
    ): BlockBreakResult =
        when (mode) {
            PlayerMode.SPECTATOR -> {
                BlockBreakResult.Protected
            }

            PlayerMode.CREATIVE -> {
                BlockBreakResult.DismantleWithoutRewards
            }

            PlayerMode.SURVIVAL, PlayerMode.ADVENTURE -> {
                if (rules.markedBlockBreak == MarkedBlockBreakPolicy.PROTECT && !bypass) {
                    BlockBreakResult.Protected
                } else {
                    BlockBreakResult.DismantleWithoutRewards
                }
            }
        }
}

/** Stops a whole movement or explosion when any candidate origin cannot be established empty. */
object BlockEffectGuard {
    fun shouldCancel(candidateMarks: Iterable<BlockMarkReadResult>): Boolean =
        candidateMarks.any { mark -> mark != BlockMarkReadResult.Unmarked }
}

sealed interface OrdinaryReplacementResult {
    data object Allow : OrdinaryReplacementResult

    data class ClearPreviousMark(
        val expectedMaterialKey: String,
    ) : OrdinaryReplacementResult

    data object DenyUnavailable : OrdinaryReplacementResult
}

/** An accepted ordinary replacement must clear any readable stale mark after the world changes. */
object OrdinaryReplacementDecision {
    fun decide(mark: BlockMarkReadResult): OrdinaryReplacementResult =
        when (mark) {
            BlockMarkReadResult.Unmarked -> {
                OrdinaryReplacementResult.Allow
            }

            is BlockMarkReadResult.Marked -> {
                OrdinaryReplacementResult.ClearPreviousMark(mark.mark.materialKey)
            }

            is BlockMarkReadResult.MaterialMismatch -> {
                OrdinaryReplacementResult.ClearPreviousMark(mark.mark.materialKey)
            }

            BlockMarkReadResult.Unavailable -> {
                OrdinaryReplacementResult.DenyUnavailable
            }
        }
}
