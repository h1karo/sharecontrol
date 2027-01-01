// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.restrictions.interaction

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.access.ActionAccessResult.Denied.AccessDenialReason
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionDefault
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionSender
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.context.WorldId
import ru.h1karo.sharecontrol.core.profiles.ProfileState
import ru.h1karo.sharecontrol.core.restrictions.interaction.Producer.Decision
import ru.h1karo.sharecontrol.core.restrictions.interaction.Producer.Decision.Refusal
import java.util.UUID

internal class ProductionTest {
    private val grant = ActionAccessResult.Allowed

    @Test
    fun pendingAndQuarantinedActorsNeverReachPermissionLookup() {
        val world = WorldId(UUID(0, 1))
        val actor = Producer(PlayerMode.SURVIVAL, world)
        val ready = ProfileState(PlayerMode.SURVIVAL, usableProfile = true, pendingOrQuarantined = false)
        assertTrue(actor.ready(ready, admitsCreative = false))
        assertFalse(actor.ready(ready.copy(pendingOrQuarantined = true), admitsCreative = true))
        assertFalse(actor.ready(ready.copy(usableProfile = false), admitsCreative = true))
        assertFalse(actor.ready(ready.copy(activeMode = PlayerMode.CREATIVE), admitsCreative = true))

        val builder = Producer(PlayerMode.CREATIVE, world)
        val creative = ready.copy(activeMode = PlayerMode.CREATIVE)
        assertFalse(builder.ready(creative, admitsCreative = false))
        assertTrue(builder.ready(creative, admitsCreative = true))
    }

    @Test
    fun onlyReadyOrdinaryProfilesCanProduce() {
        for (mode in listOf(PlayerMode.SURVIVAL, PlayerMode.ADVENTURE)) {
            for (admission in listOf(true, false)) {
                assertEquals(Decision.Allow, directProduction(mode, admission, grant))

                for (reason in AccessDenialReason.entries) {
                    val cause = if (reason == AccessDenialReason.PROVIDER_FAILURE) IllegalStateException() else null
                    val denied = ActionAccessResult.Denied(reason, cause)
                    assertEquals(Refusal.NoPermission(denied), directProduction(mode, admission, denied))
                }
            }
        }

        assertEquals(Refusal.Unavailable(), directProduction(null, true, grant))
        assertEquals(Refusal.Unavailable(), directProduction(PlayerMode.SPECTATOR, true, grant))
        assertEquals(Refusal.Unavailable(), directProduction(PlayerMode.CREATIVE, false, grant))
        assertEquals(Refusal.UnsafeSource, directProduction(PlayerMode.CREATIVE, true, grant))
    }

    @Test
    fun actionsHaveIndependentOrdinaryGrants() {
        val permissions = ProductionAction.entries.map { it.permission }
        assertEquals(permissions.size, permissions.distinctBy { it.node }.size)

        for (permission in permissions) {
            assertEquals(PermissionDefault.EVERYONE, permission.default)
            assertEquals(setOf(PermissionSender.PLAYER), permission.allowedSenders)
        }
    }

    @Test
    fun neitherMiningPolicyAllowsMachineRewardsFromMarkedOrAmbiguousInputs() {
        val mark = BlockMark("stone", BlockAttribution(UUID(1, 2)))
        for (policy in MarkedBlockBreakPolicy.entries) {
            val rules = BlockRules.of(policy, setOf(CreativeBlockMaterial.STONE))
            assertTrue(rules.allowsCreativePlacement("stone"))
            assertFalse(rules.allowsCreativePlacement("white_bed"))
            assertFalse(rules.allowsCreativePlacement("dispenser"))
            assertEquals(MachineProduction.ALLOW, rules.machineProduction(BlockMarkReadResult.Unmarked))
            assertEquals(MachineProduction.UNAVAILABLE, rules.machineProduction(BlockMarkReadResult.Unavailable))

            val mismatch = BlockMarkReadResult.MaterialMismatch(mark)
            assertEquals(MachineProduction.UNAVAILABLE, rules.machineProduction(mismatch))
            val expected =
                when (policy) {
                    MarkedBlockBreakPolicy.PROTECT -> MachineProduction.PROTECTED
                    MarkedBlockBreakPolicy.DISMANTLE_WITHOUT_REWARDS -> MachineProduction.NO_REWARDS
                }
            assertEquals(expected, rules.machineProduction(BlockMarkReadResult.Marked(mark)))
        }
    }
}
