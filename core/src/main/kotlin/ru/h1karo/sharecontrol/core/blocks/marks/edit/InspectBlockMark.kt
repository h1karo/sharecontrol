// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks.edit

import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition

/** Performs a read-only inspection using the same store as placement and mining. */
class InspectBlockMark(
    private val marks: BlockMarks,
) {
    operator fun invoke(
        position: BlockPosition,
        observedMaterialKey: String,
    ): BlockMarkReadResult = marks.read(position, observedMaterialKey)
}
