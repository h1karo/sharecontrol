// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks.edit

import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkConflictException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEdit
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEditResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkUnavailableException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial

/** Request a conditional correction of a live single block. */
class ClearBlockMark(
    private val marks: BlockMarks,
) {
    /**
     * Return a policy denial or the completed edit, including a verified no-op.
     *
     * @throws BlockMarkConflictException if the position is reserved or the material or record changed.
     * @throws BlockMarkUnavailableException if storage cannot verify or apply the edit.
     */
    @Throws(BlockMarkConflictException::class, BlockMarkUnavailableException::class)
    operator fun invoke(
        position: BlockPosition,
        liveMaterial: String,
        expectedMark: BlockMarks.Expected,
    ): BlockMarkEditResult.Stored =
        if (expectedMark.requiresBatch(CreativeBlockMaterial.isMultipart(liveMaterial))) {
            BlockMarkEditResult.MultiPosition
        } else {
            marks.editBlockMark(position, liveMaterial, expectedMark, BlockMarkEdit.Clear)
        }
}
