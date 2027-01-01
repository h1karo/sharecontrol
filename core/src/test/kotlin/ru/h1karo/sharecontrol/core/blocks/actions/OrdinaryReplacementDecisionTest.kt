// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.actions

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import java.util.UUID

internal class OrdinaryReplacementDecisionTest {
    private val attribution = BlockAttribution(UUID.fromString("b8bb189e-8bf9-3888-9912-ace4e6543002"))

    @Test
    fun replacementClearsReadableStaleMarksAndPreservesUnknownData() {
        val mark = BlockMark("stone", attribution)

        assertEquals(
            OrdinaryReplacementDecision.Result.ClearPreviousMark(mark),
            OrdinaryReplacementDecision.decide(BlockMarkReadResult.MaterialMismatch(mark)),
        )
        assertEquals(
            OrdinaryReplacementDecision.Result.DenyUnavailable,
            OrdinaryReplacementDecision.decide(BlockMarkReadResult.Unavailable),
        )
    }
}
