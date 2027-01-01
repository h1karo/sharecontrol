// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks.edit

import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkWriteResult
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility

sealed interface BlockMarkEditResult {
    data class Completed(
        val writeResult: BlockMarkWriteResult,
    ) : BlockMarkEditResult

    data class IneligibleMaterial(
        val denial: CreativeMaterialEligibility.Denied,
    ) : BlockMarkEditResult

    data object MultiPosition : BlockMarkEditResult
}
