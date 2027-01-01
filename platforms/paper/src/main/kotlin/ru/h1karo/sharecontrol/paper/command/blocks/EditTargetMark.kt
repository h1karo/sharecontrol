// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.blocks

import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEdit
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkWriteResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.edit.BlockMarkEditResult
import ru.h1karo.sharecontrol.core.blocks.marks.edit.ClearBlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.edit.SetBlockMark
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility

internal class EditTargetMark(
    private val setBlockMark: SetBlockMark,
    private val clearBlockMark: ClearBlockMark,
) {
    /**
     * Compares the complete inspected record before changing a single position.
     * An unreadable record has no safe expectation and returns [Outcome.Unavailable] without a write.
     *
     * @throws ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkConflictException for a changed or multipart target.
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

        return when (edit) {
            is BlockMarkEdit.Mark -> {
                val result = setBlockMark(target.position, target.materialKey, edit.attribution, expected, rules)
                outcome(edit, result)
            }

            BlockMarkEdit.Clear -> {
                if (current is BlockMarkReadResult.MaterialMismatch && isUnsupportedOre(target, rules)) {
                    Outcome.StaleUnsupportedOre
                } else {
                    val result = clearBlockMark(target.position, target.materialKey, expected)
                    outcome(edit, result)
                }
            }
        }
    }

    sealed interface Outcome {
        sealed interface Changed : Outcome {
            val before: BlockMark?
            val after: BlockMark?

            data class Marked(
                override val before: BlockMark?,
                override val after: BlockMark,
            ) : Changed {
                init {
                    require(before != after)
                }
            }

            data class Cleared(
                override val before: BlockMark,
            ) : Changed {
                override val after: BlockMark? = null
            }
        }

        data object AlreadyMarked : Outcome

        data object AlreadyUnmarked : Outcome

        data class IneligibleMaterial(
            val denial: CreativeMaterialEligibility.Denied,
        ) : Outcome

        data object MultiPosition : Outcome

        data object StaleUnsupportedOre : Outcome

        data object Unavailable : Outcome
    }

    private fun outcome(
        edit: BlockMarkEdit,
        result: BlockMarkEditResult,
    ): Outcome =
        when (result) {
            is BlockMarkEditResult.Completed -> completed(edit, result.writeResult)
            is BlockMarkEditResult.IneligibleMaterial -> Outcome.IneligibleMaterial(result.denial)
            BlockMarkEditResult.MultiPosition -> Outcome.MultiPosition
        }

    private fun completed(
        edit: BlockMarkEdit,
        write: BlockMarkWriteResult,
    ): Outcome =
        when (write) {
            is BlockMarkWriteResult.Changed -> {
                val after = write.after
                if (after == null) {
                    Outcome.Changed.Cleared(checkNotNull(write.before))
                } else {
                    Outcome.Changed.Marked(before = write.before, after = after)
                }
            }

            BlockMarkWriteResult.Unchanged -> {
                when (edit) {
                    is BlockMarkEdit.Mark -> Outcome.AlreadyMarked
                    BlockMarkEdit.Clear -> Outcome.AlreadyUnmarked
                }
            }
        }

    private fun isUnsupportedOre(
        target: BlockCommandTarget.Found,
        rules: BlockRules,
    ): Boolean {
        val material = target.materialKey
        return target.isOre && rules.evaluateCreativeMaterial(material) is CreativeMaterialEligibility.Denied
    }
}
