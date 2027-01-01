// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.actions

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.access.ActionAccessResult.Denied.AccessDenialReason
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility.CreativeMaterialDenialReason
import ru.h1karo.sharecontrol.core.context.PlayerMode

internal class CreativePlacementDecisionTest {
    private val stoneOnlyRules = BlockRules.of(MarkedBlockBreakPolicy.PROTECT, setOf(CreativeBlockMaterial.STONE))

    @Test
    fun authorizedCreativePlacementMarksConfiguredStone() {
        assertEquals(CreativePlacementDecision.Result.MarkCreativeBlock, placement("stone"))
    }

    @Test
    fun accessDenialPrecedesMaterialChecks() {
        val denied = ActionAccessResult.Denied(AccessDenialReason.PERMISSION_NOT_GRANTED)
        for (material in listOf("stone", "glass", "chest", "white_bed")) {
            assertEquals(CreativePlacementDecision.Result.AccessDenied, placement(material, denied))
        }
    }

    @Test
    fun unconfiguredMaterialsAndBedsKeepTheWorldDenial() {
        val denial = CreativeMaterialEligibility.Denied(CreativeMaterialDenialReason.NOT_CONFIGURED)
        assertEquals(CreativePlacementDecision.Result.MaterialDenied(denial), placement("glass"))
        assertEquals(CreativePlacementDecision.Result.MaterialDenied(denial), placement("white_bed"))
    }

    @Test
    fun unreviewedMaterialsAndBedsKeepTheMaterialDenial() {
        val denial = CreativeMaterialEligibility.Denied(CreativeMaterialDenialReason.UNVERIFIED_MATERIAL)
        assertEquals(CreativePlacementDecision.Result.MaterialDenied(denial), placement("chest"))
        assertEquals(CreativePlacementDecision.Result.MaterialDenied(denial), placement("red_bed"))
    }

    private fun placement(
        material: String,
        access: ActionAccessResult = ActionAccessResult.Allowed,
    ) = CreativePlacementDecision.decide(PlayerMode.CREATIVE, stoneOnlyRules, access, material)

    @Test
    fun survivalPlacementDoesNotNeedCreativeAccess() {
        assertEquals(
            CreativePlacementDecision.Result.AllowOrdinaryPlacement,
            CreativePlacementDecision.decide(
                PlayerMode.SURVIVAL,
                stoneOnlyRules,
                ActionAccessResult.Denied(AccessDenialReason.PERMISSION_NOT_GRANTED),
                "diamond_ore",
            ),
        )
    }
}
