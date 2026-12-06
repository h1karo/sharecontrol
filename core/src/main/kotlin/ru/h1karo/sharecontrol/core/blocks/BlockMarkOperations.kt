// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks

/** Applies world eligibility before requesting a conditional persistence write. */
class SetBlockMark(
    private val marks: BlockMarks,
    private val rules: BlockRules,
) {
    operator fun invoke(
        position: BlockPosition,
        observedMaterialKey: String,
        attribution: BlockAttribution,
    ): SetBlockMarkResult {
        if (!rules.allowsSinglePositionMark(observedMaterialKey)) {
            return SetBlockMarkResult.IneligibleMaterial
        }

        return when (marks.setBlockMark(position, observedMaterialKey, attribution)) {
            StoredMarkSetResult.Marked -> SetBlockMarkResult.Marked
            StoredMarkSetResult.AlreadyMarked -> SetBlockMarkResult.AlreadyMarked
            StoredMarkSetResult.MaterialChanged -> SetBlockMarkResult.MaterialChanged
            StoredMarkSetResult.Unavailable -> SetBlockMarkResult.Unavailable
        }
    }

    operator fun invoke(
        position: BlockPosition,
        observedMaterialKey: String,
        attribution: BlockAttribution,
        expectedMark: BlockMark?,
    ): BlockMarkEditResult =
        when (val eligibility = rules.evaluateCreativeMaterial(observedMaterialKey)) {
            CreativeMaterialEligibility.Allowed -> {
                if (isMultipart(observedMaterialKey) || isMultipart(expectedMark?.materialKey)) {
                    BlockMarkEditResult.MultiPosition
                } else {
                    marks.editBlockMark(position, observedMaterialKey, expectedMark, BlockMarkEdit.Mark(attribution))
                }
            }

            is CreativeMaterialEligibility.Denied -> {
                BlockMarkEditResult.IneligibleMaterial(eligibility.reason)
            }
        }
}

/** Performs a read-only inspection using the same store as placement and mining. */
class InspectBlockMark(
    private val marks: BlockMarks,
) {
    operator fun invoke(
        position: BlockPosition,
        observedMaterialKey: String,
    ): BlockMarkReadResult = marks.read(position, observedMaterialKey)
}

/** Clears only the expected record, including after the corresponding world block is removed. */
class ClearBlockMark(
    private val marks: BlockMarks,
) {
    operator fun invoke(
        position: BlockPosition,
        expectedMaterialKey: String,
    ): ClearBlockMarkResult =
        if (isMultipart(expectedMaterialKey)) {
            ClearBlockMarkResult.RequiresBatch
        } else {
            marks.clearBlockMark(position, expectedMaterialKey)
        }

    operator fun invoke(
        position: BlockPosition,
        liveMaterial: String,
        expectedMark: BlockMark?,
    ): BlockMarkEditResult.Stored =
        if (isMultipart(liveMaterial) || isMultipart(expectedMark?.materialKey)) {
            BlockMarkEditResult.MultiPosition
        } else {
            marks.editBlockMark(position, liveMaterial, expectedMark, BlockMarkEdit.Clear)
        }
}

private fun isMultipart(material: String?): Boolean = material?.let(CreativeBlockMaterial::fromKey)?.multipart == true
