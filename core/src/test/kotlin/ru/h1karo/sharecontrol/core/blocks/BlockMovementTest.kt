// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.actions.DestructionPlan
import ru.h1karo.sharecontrol.core.blocks.actions.PlanBlockMovement
import ru.h1karo.sharecontrol.core.blocks.actions.PlanBlockMovement.BlockMovement
import ru.h1karo.sharecontrol.core.blocks.actions.PlanBlockMovement.BlockTransfer
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial
import ru.h1karo.sharecontrol.core.context.WorldId
import java.util.UUID

internal class BlockMovementTest {
    private val first = BlockPosition(WorldId(UUID(0, 1)), x = 1, y = 10, z = 2)
    private val middle = first.copy(x = 2)
    private val last = first.copy(x = 3)
    private val mark = BlockMark("stone", BlockAttribution(UUID(0, 2)), UUID(0, 3))
    private val next = mark.copy(revision = UUID(0, 4))
    private val records = mapOf(first to mark, middle to next, last to null)
    private val materials = mapOf(first to "stone", middle to "stone", last to "torch")
    private val push = BlockTransfer(first, middle, supported = true)
    private val shift = BlockTransfer(middle, last, supported = true)
    private val destroy = BlockTransfer(last, null, supported = true)
    private val chain = listOf(destroy, shift, push)

    @Test
    fun overlappingTargetsUseOriginalRecordsInEitherMiningPolicy() {
        for (policy in MarkedBlockBreakPolicy.entries) {
            val result = plan(chain, policy = policy)
            assertEquals(mapOf(first to null, middle to mark, last to next), result?.result)
            val mixed = plan(chain, records + (middle to null), policy)
            assertEquals(mapOf(first to null, middle to mark, last to null), mixed?.result)
        }
    }

    @Test
    fun rejectIncompleteConflictingOrUnsupportedChains() {
        assertNull(plan(chain + push))
        assertNull(plan(listOf(push, shift.copy(target = middle))))
        assertNull(plan(listOf(push, shift.copy(target = first))))
        assertNull(plan(listOf(push.copy(target = last), shift.copy(target = first))))
        assertNull(plan(listOf(push, shift.copy(supported = false))))
        assertNull(plan(chain, records - middle))
        assertNull(plan(chain, records + (last to mark.copy(materialKey = "torch"))))
        assertNull(plan(chain, records + (middle to mark.copy(materialKey = "glass"))))
        assertNull(plan(chain, writable = false))
    }

    @Test
    fun destructionPreservesOnlyMarkedPositionsAndRejectsUnreadableBatches() {
        val mixed = mapOf(first to BlockMarkReadResult.Marked(mark), middle to BlockMarkReadResult.Unmarked)
        assertEquals(setOf(first), DestructionPlan.decide(mixed)?.preserved)
        assertNull(DestructionPlan.decide(mixed + (last to BlockMarkReadResult.Unavailable)))
        assertNull(DestructionPlan.decide(mixed + (last to BlockMarkReadResult.MaterialMismatch(mark))))
    }

    @Test
    fun movementAndCopiesRetainOrderedRecordsIncludingVacatedPositions() {
        val snapshot = BlockMarkBatchSnapshot(records, canWrite = true)
        val mutable = records.toMutableMap()
        val movement = BlockMovement(snapshot, mutable)
        val replacement = linkedMapOf(last to next, middle to mark, first to null)
        val copy = movement.copy(result = replacement)
        mutable.clear()
        replacement.clear()

        assertEquals(BlockMovement(snapshot, records), movement)
        assertEquals(movement, movement.copy())
        assertEquals(movement.hashCode(), movement.copy().hashCode())
        assertEquals(listOf(last, middle, first), copy.result.keys.toList())
        assertEquals(mapOf(first to null, middle to mark, last to next), copy.result)
    }

    @Test
    fun blastPlansAndCopiesRetainTheProtectedPositionsInOrder() {
        val original = linkedSetOf(middle, first)
        val plan = DestructionPlan(original)
        val next = linkedSetOf(last, first)
        val copy = plan.copy(next)
        original.clear()
        next.clear()

        assertEquals(DestructionPlan(setOf(first, middle)), plan)
        assertEquals(plan, plan.copy())
        assertEquals(plan.hashCode(), plan.copy().hashCode())
        assertEquals(listOf(middle, first), plan.preserved.toList())
        assertEquals(listOf(last, first), copy.preserved.toList())
    }

    private fun plan(
        transfers: List<BlockTransfer>,
        marks: Map<BlockPosition, BlockMark?> = records,
        policy: MarkedBlockBreakPolicy = MarkedBlockBreakPolicy.PROTECT,
        writable: Boolean = true,
    ): BlockMovement? =
        PlanBlockMovement.decide(
            BlockMarkBatchSnapshot(marks, writable),
            materials,
            transfers,
            BlockRules.of(policy, setOf(CreativeBlockMaterial.STONE)),
        )
}
