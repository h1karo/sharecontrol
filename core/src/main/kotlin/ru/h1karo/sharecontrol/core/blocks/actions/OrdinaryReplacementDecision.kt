// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.actions

import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult

/** An accepted ordinary replacement must clear any readable stale mark after the world changes. */
object OrdinaryReplacementDecision {
    sealed interface Result {
        data object Allow : Result

        data class ClearPreviousMark(
            val expectedMark: BlockMark,
        ) : Result

        data object DenyUnavailable : Result
    }

    fun decide(mark: BlockMarkReadResult): Result =
        when (mark) {
            BlockMarkReadResult.Unmarked -> {
                Result.Allow
            }

            is BlockMarkReadResult.Marked -> {
                Result.ClearPreviousMark(mark.mark)
            }

            is BlockMarkReadResult.MaterialMismatch -> {
                Result.ClearPreviousMark(mark.mark)
            }

            BlockMarkReadResult.Unavailable -> {
                Result.DenyUnavailable
            }
        }
}
