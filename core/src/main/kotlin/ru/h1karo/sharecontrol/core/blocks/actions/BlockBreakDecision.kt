// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.actions

import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.core.context.PlayerMode

/**
 * Decides the final break policy from an authoritative mark read. A bypass can permit removal,
 * but never changes the reward-free result for a known marked block.
 */
object BlockBreakDecision {
    sealed interface Result {
        /** Preserve vanilla behavior and rewards for an established unmarked block. */
        data object Vanilla : Result

        /** Cancel before the world changes because the block is protected or its origin is uncertain. */
        data object Protected : Result

        /** Allow removal while suppressing both item drops and experience. */
        data class DismantleWithoutRewards(
            val mark: BlockMark,
        ) : Result
    }

    fun decide(
        mode: PlayerMode,
        rules: BlockRules,
        mark: BlockMarkReadResult,
        bypass: Boolean,
    ): Result =
        when (mark) {
            BlockMarkReadResult.Unmarked -> Result.Vanilla
            BlockMarkReadResult.Unavailable, is BlockMarkReadResult.MaterialMismatch -> Result.Protected
            is BlockMarkReadResult.Marked -> decideMarkedBreak(mode, rules, mark.mark, bypass)
        }

    private fun decideMarkedBreak(
        mode: PlayerMode,
        rules: BlockRules,
        mark: BlockMark,
        bypass: Boolean,
    ): Result =
        when (mode) {
            PlayerMode.SPECTATOR -> {
                Result.Protected
            }

            PlayerMode.CREATIVE -> {
                Result.DismantleWithoutRewards(mark)
            }

            PlayerMode.SURVIVAL, PlayerMode.ADVENTURE -> {
                if (rules.markedBlockBreak == MarkedBlockBreakPolicy.PROTECT && !bypass) {
                    Result.Protected
                } else {
                    Result.DismantleWithoutRewards(mark)
                }
            }
        }
}
