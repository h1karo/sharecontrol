// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks.edit

import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkConflictException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEdit
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkUnavailableException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility

/** Applies world eligibility before requesting a conditional persistence write. */
class SetBlockMark(
    private val marks: BlockMarks,
) {
    /**
     * Return a policy denial or the completed edit, including a verified no-op.
     *
     * @throws BlockMarkConflictException if reserved, changed or found to span multiple positions at write time.
     * @throws BlockMarkUnavailableException if storage cannot verify or apply the edit.
     */
    @Throws(BlockMarkConflictException::class, BlockMarkUnavailableException::class)
    operator fun invoke(
        position: BlockPosition,
        observedMaterialKey: String,
        attribution: BlockAttribution,
        expectedMark: BlockMarks.Expected,
        rules: BlockRules,
    ): BlockMarkEditResult =
        when (val eligibility = rules.evaluateCreativeMaterial(observedMaterialKey)) {
            is CreativeMaterialEligibility.Allowed -> {
                if (expectedMark.requiresBatch(eligibility.material.multipart)) {
                    BlockMarkEditResult.MultiPosition
                } else {
                    val edit = BlockMarkEdit.Mark(attribution)
                    val write = marks.editBlockMark(position, observedMaterialKey, expectedMark, edit)
                    BlockMarkEditResult.Completed(write)
                }
            }

            is CreativeMaterialEligibility.Denied -> {
                BlockMarkEditResult.IneligibleMaterial(eligibility)
            }
        }
}
