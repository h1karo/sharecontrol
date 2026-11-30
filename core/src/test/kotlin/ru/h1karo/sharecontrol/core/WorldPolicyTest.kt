package ru.h1karo.sharecontrol.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.BlockRules
import ru.h1karo.sharecontrol.core.blocks.CreativeBlockMaterial
import ru.h1karo.sharecontrol.core.blocks.CreativeMaterialDenialReason
import ru.h1karo.sharecontrol.core.blocks.CreativeMaterialEligibility
import ru.h1karo.sharecontrol.core.blocks.MarkedBlockBreakPolicy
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
        assertEquals(
            CreativeMaterialEligibility.Allowed,
            BlockRules
                .of(MarkedBlockBreakPolicy.PROTECT, setOf(CreativeBlockMaterial.STONE))
                .evaluateCreativeMaterial("stone"),
        )
    }

    @Test
    fun verifiedButUnconfiguredMaterialHasADistinctDenial() {
        val result =
            BlockRules
                .of(MarkedBlockBreakPolicy.PROTECT, setOf(CreativeBlockMaterial.STONE))
                .evaluateCreativeMaterial("glass")

        assertEquals(
            CreativeMaterialEligibility.Denied(CreativeMaterialDenialReason.NOT_CONFIGURED),
            result,
        )
    }

    @Test
    fun unverifiedMaterialCannotBeEnabledByConfiguration() {
        val result =
            BlockRules
                .of(MarkedBlockBreakPolicy.PROTECT, setOf(CreativeBlockMaterial.STONE))
                .evaluateCreativeMaterial("diamond_ore")

        assertInstanceOf(CreativeMaterialEligibility.Denied::class.java, result)
        assertEquals(
            CreativeMaterialDenialReason.UNVERIFIED_MATERIAL,
            (result as CreativeMaterialEligibility.Denied).reason,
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
