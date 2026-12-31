// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.blocks

import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEdit
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEditResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.edit.ClearBlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.edit.SetBlockMark
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility

internal class EditTargetMark(
    private val marks: BlockMarks,
) {
    private val clearBlockMark = ClearBlockMark(marks)

    /**
     * Compares the complete inspected record before changing a single position.
     * An unreadable record has no safe expectation and returns [Outcome.Unavailable] without a write.
     *
     * @throws ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkConflictException if the target changed.
     * @throws ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkUnavailableException if storage fails.
     */
    operator fun invoke(
        edit: BlockMarkEdit,
        target: BlockCommandTarget.Found,
        rules: BlockRules,
        current: BlockMarkReadResult,
    ): Outcome {
        val expected =
            when (current) {
                is BlockMarkReadResult.Marked -> BlockMarks.Expected.Present(current.mark)
                is BlockMarkReadResult.MaterialMismatch -> BlockMarks.Expected.Present(current.mark)
                BlockMarkReadResult.Unmarked -> BlockMarks.Expected.Absent
                BlockMarkReadResult.Unavailable -> return Outcome.Unavailable
            }

        val result =
            when (edit) {
                is BlockMarkEdit.Mark -> {
                    SetBlockMark(marks, rules)(target.position, target.materialKey, edit.attribution, expected)
                }

                BlockMarkEdit.Clear -> {
                    if (current is BlockMarkReadResult.MaterialMismatch && isUnsupportedOre(target, rules)) {
                        BlockMarkEditResult.StaleUnsupportedOre
                    } else {
                        clearBlockMark(target.position, target.materialKey, expected)
                    }
                }
            }

        return Outcome.Evaluated(result)
    }

    sealed interface Outcome {
        data object Unavailable : Outcome

        data class Evaluated(
            val result: BlockMarkEditResult,
        ) : Outcome
    }

    private fun isUnsupportedOre(
        target: BlockCommandTarget.Found,
        rules: BlockRules,
    ): Boolean {
        val material = target.materialKey
        return target.isOre && rules.evaluateCreativeMaterial(material) is CreativeMaterialEligibility.Denied
    }
}
