// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks.edit

import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial

internal fun BlockMarks.Expected.requiresBatch(liveMaterial: String): Boolean {
    if (CreativeBlockMaterial.isMultipart(liveMaterial)) {
        return true
    }

    return this is BlockMarks.Expected.Present && CreativeBlockMaterial.isMultipart(mark.materialKey)
}
