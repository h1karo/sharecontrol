// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility.CreativeMaterialDenialReason
import ru.h1karo.sharecontrol.core.context.WorldId
import java.util.UUID

internal class WorldPolicyTest {
    @Test
    fun worldIdentityRoundTripsThroughItsStableUuid() {
        val uuid = UUID.fromString("a3bb189e-8bf9-3888-9912-ace4e6543002")

        assertEquals(WorldId(uuid), WorldId.parse(uuid.toString()))
    }

    @Test
    fun verifiedAndConfiguredBuildingMaterialsAreAdmitted() {
        val rules = BlockRules.of(MarkedBlockBreakPolicy.PROTECT, setOf(CreativeBlockMaterial.STONE))

        val allowed = CreativeMaterialEligibility.Allowed(CreativeBlockMaterial.STONE)
        assertEquals(allowed, rules.evaluateCreativeMaterial("stone"))
    }

    @Test
    fun verifiedButUnconfiguredMaterialHasADistinctDenial() {
        val rules = BlockRules.of(MarkedBlockBreakPolicy.PROTECT, setOf(CreativeBlockMaterial.STONE))

        assertEquals(
            CreativeMaterialEligibility.Denied(CreativeMaterialDenialReason.NOT_CONFIGURED),
            rules.evaluateCreativeMaterial("glass"),
        )
    }

    @Test
    fun unverifiedMaterialCannotBeEnabledByConfiguration() {
        val rules = BlockRules.of(MarkedBlockBreakPolicy.PROTECT, setOf(CreativeBlockMaterial.STONE))

        assertEquals(
            CreativeMaterialEligibility.Denied(CreativeMaterialDenialReason.UNVERIFIED_MATERIAL),
            rules.evaluateCreativeMaterial("chest"),
        )
    }

    @Test
    fun blockRulesCopyAndExposeAnImmutableMaterialSet() {
        val configuredMaterials = mutableSetOf(CreativeBlockMaterial.STONE)
        val rules = BlockRules.of(MarkedBlockBreakPolicy.PROTECT, configuredMaterials)
        configuredMaterials.add(CreativeBlockMaterial.GLASS)

        assertEquals(setOf(CreativeBlockMaterial.STONE), rules.creativeMaterials)
        assertThrows(UnsupportedOperationException::class.java) {
            (rules.creativeMaterials as MutableSet).add(CreativeBlockMaterial.GLASS)
        }
    }
}
