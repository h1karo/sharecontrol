// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.actions

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial
import ru.h1karo.sharecontrol.core.context.PlayerMode
import java.util.UUID

internal class BlockOriginSafetyTest {
    private val attribution = BlockAttribution(UUID.fromString("b8bb189e-8bf9-3888-9912-ace4e6543002"))
    private val stoneOnlyRules = BlockRules.of(MarkedBlockBreakPolicy.PROTECT, setOf(CreativeBlockMaterial.STONE))

    @Test
    fun unavailableAndMismatchedOriginsFailClosedAndStopWholeEffects() {
        val mismatch = BlockMarkReadResult.MaterialMismatch(BlockMark("stone", attribution))
        val candidates = listOf(BlockMarkReadResult.Unmarked, mismatch)

        assertEquals(
            BlockBreakDecision.Result.Protected,
            BlockBreakDecision.decide(PlayerMode.SURVIVAL, stoneOnlyRules, mismatch, true),
        )
        assertEquals(
            BlockBreakDecision.Result.Protected,
            BlockBreakDecision.decide(PlayerMode.SURVIVAL, stoneOnlyRules, BlockMarkReadResult.Unavailable, true),
        )
        assertTrue(BlockEffectGuard.shouldCancel(candidates))
        assertTrue(BlockEffectGuard.shouldCancel(listOf(BlockMarkReadResult.Unavailable)))
        assertFalse(BlockEffectGuard.shouldCancel(listOf(BlockMarkReadResult.Unmarked)))
    }
}
