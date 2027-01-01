// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.actions

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial
import ru.h1karo.sharecontrol.core.context.PlayerMode
import java.util.UUID

internal class BlockBreakDecisionTest {
    private val attribution = BlockAttribution(UUID.fromString("b8bb189e-8bf9-3888-9912-ace4e6543002"))

    @Test
    fun breakPolicyNeverGrantsRewardsForMarkedBlocks() {
        val marked = BlockMarkReadResult.Marked(BlockMark("stone", attribution, UUID.randomUUID()))
        val protected = BlockRules.of(MarkedBlockBreakPolicy.PROTECT, setOf(CreativeBlockMaterial.STONE))
        val dismantle =
            BlockRules.of(MarkedBlockBreakPolicy.DISMANTLE_WITHOUT_REWARDS, setOf(CreativeBlockMaterial.STONE))

        assertEquals(
            BlockBreakDecision.Result.Protected,
            BlockBreakDecision.decide(PlayerMode.SURVIVAL, protected, marked, false),
        )
        assertEquals(
            BlockBreakDecision.Result.DismantleWithoutRewards(marked.mark),
            BlockBreakDecision.decide(PlayerMode.SURVIVAL, protected, marked, true),
        )
        assertEquals(
            BlockBreakDecision.Result.DismantleWithoutRewards(marked.mark),
            BlockBreakDecision.decide(PlayerMode.SURVIVAL, dismantle, marked, false),
        )
        assertEquals(
            BlockBreakDecision.Result.DismantleWithoutRewards(marked.mark),
            BlockBreakDecision.decide(PlayerMode.CREATIVE, protected, marked, false),
        )
    }

    @Test
    fun bypassDismantlesEitherBedHalfWithTheSharedRevision() {
        val mark = BlockMark("white_bed", attribution, UUID.randomUUID())
        val bed = BlockMarkReadResult.Marked(mark)
        val rules = BlockRules.of(MarkedBlockBreakPolicy.PROTECT, setOf(CreativeBlockMaterial.WHITE_BED))

        val protected = BlockBreakDecision.decide(PlayerMode.SURVIVAL, rules, bed, bypass = false)
        assertEquals(BlockBreakDecision.Result.Protected, protected)
        assertEquals(
            BlockBreakDecision.Result.DismantleWithoutRewards(mark),
            BlockBreakDecision.decide(PlayerMode.SURVIVAL, rules, bed, true),
        )
        assertEquals(
            BlockBreakDecision.Result.Vanilla,
            BlockBreakDecision.decide(PlayerMode.SURVIVAL, rules, BlockMarkReadResult.Unmarked, true),
        )
    }
}
