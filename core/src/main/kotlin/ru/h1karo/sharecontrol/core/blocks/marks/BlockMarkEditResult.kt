// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks

import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility

sealed interface BlockMarkEditResult {
    sealed interface Stored : BlockMarkEditResult

    data class Changed(
        val before: BlockMark?,
        val after: BlockMark?,
    ) : Stored

    data object Unchanged : Stored

    data class IneligibleMaterial(
        val denial: CreativeMaterialEligibility.Denied,
    ) : BlockMarkEditResult

    data object StaleUnsupportedOre : BlockMarkEditResult

    data object MultiPosition : Stored
}
