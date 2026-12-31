// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.restrictions.interaction

import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules.MarkedBlockBreakPolicy

enum class MachineProduction {
    ALLOW,
    UNAVAILABLE,
    PROTECTED,
    NO_REWARDS,
}

/** Dismantling a marked block without rewards never grants a right to extract a machine output. */
fun BlockRules.machineProduction(origin: BlockMarkReadResult): MachineProduction =
    when (origin) {
        BlockMarkReadResult.Unmarked -> MachineProduction.ALLOW
        BlockMarkReadResult.Unavailable, is BlockMarkReadResult.MaterialMismatch -> MachineProduction.UNAVAILABLE
        is BlockMarkReadResult.Marked -> markedOutput()
    }

private fun BlockRules.markedOutput(): MachineProduction =
    when (markedBlockBreak) {
        MarkedBlockBreakPolicy.PROTECT -> MachineProduction.PROTECTED
        MarkedBlockBreakPolicy.DISMANTLE_WITHOUT_REWARDS -> MachineProduction.NO_REWARDS
    }
