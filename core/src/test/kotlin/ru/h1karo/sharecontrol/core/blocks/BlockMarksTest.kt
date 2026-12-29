// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.access.ActionAccessResult.Denied.AccessDenialReason
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.context.WorldId
import java.util.UUID

internal class BlockMarksTest {
    private val world = WorldId(UUID.fromString("a3bb189e-8bf9-3888-9912-ace4e6543002"))
    private val position = BlockPosition(world, -17, -64, 32)
    private val attribution = BlockAttribution(UUID.fromString("b8bb189e-8bf9-3888-9912-ace4e6543002"))
    private val stoneOnlyRules = BlockRules.of(MarkedBlockBreakPolicy.PROTECT, setOf(CreativeBlockMaterial.STONE))

    @Test
    fun creativePlacementRequiresAccessAndConfiguredEligibleMaterial() {
        assertEquals(
            CreativePlacementResult.MarkCreativeBlock,
            CreativePlacementDecision.decide(
                PlayerMode.CREATIVE,
                stoneOnlyRules,
                ActionAccessResult.Allowed,
                "stone",
            ),
        )
        assertEquals(
            CreativePlacementResult.Denied(CreativePlacementDenial.ACCESS_DENIED),
            CreativePlacementDecision.decide(
                PlayerMode.CREATIVE,
                stoneOnlyRules,
                ActionAccessResult.Denied(AccessDenialReason.PERMISSION_NOT_GRANTED),
                "stone",
            ),
        )
        assertEquals(
            CreativePlacementResult.Denied(CreativePlacementDenial.INELIGIBLE_MATERIAL),
            CreativePlacementDecision.decide(
                PlayerMode.CREATIVE,
                stoneOnlyRules,
                ActionAccessResult.Allowed,
                "glass",
            ),
        )
        assertEquals(
            CreativePlacementResult.AllowOrdinaryPlacement,
            CreativePlacementDecision.decide(
                PlayerMode.SURVIVAL,
                stoneOnlyRules,
                ActionAccessResult.Denied(AccessDenialReason.PERMISSION_NOT_GRANTED),
                "diamond_ore",
            ),
        )
    }

    @Test
    fun markWritesCheckEligibilityBeforeCallingStorage() {
        val marks = RecordingBlockMarks()
        val setBlockMark = SetBlockMark(marks, stoneOnlyRules)

        assertEquals(
            SetBlockMarkResult.IneligibleMaterial,
            setBlockMark(position, "diamond_ore", attribution),
        )
        assertEquals(0, marks.setCalls)
        assertEquals(
            SetBlockMarkResult.Marked,
            setBlockMark(position, "stone", attribution),
        )
        assertEquals(1, marks.setCalls)
    }

    @Test
    fun singlePositionEditsLeaveMultipartMarksToTheBatchOperations() {
        val marks = RecordingBlockMarks()
        val rules = BlockRules.of(MarkedBlockBreakPolicy.PROTECT, setOf(CreativeBlockMaterial.WHITE_BED))

        assertEquals(CreativeMaterialEligibility.Allowed, rules.evaluateCreativeMaterial("white_bed"))
        val setMark = SetBlockMark(marks, rules)
        assertEquals(SetBlockMarkResult.IneligibleMaterial, setMark(position, "white_bed", attribution))
        assertEquals(BlockMarkEditResult.MultiPosition, setMark(position, "white_bed", attribution, null))
        assertEquals(BlockMarkEditResult.MultiPosition, ClearBlockMark(marks)(position, "white_bed", null))
        assertEquals(0, marks.editCalls)
        assertEquals(ClearBlockMarkResult.RequiresBatch, ClearBlockMark(marks)(position, "white_bed"))
        assertEquals(0, marks.setCalls)
        assertEquals(0, marks.clearCalls)
    }

    @Test
    fun singlePositionMarkRejectsStorageAndFallingBlockMaterials() {
        val marks = RecordingBlockMarks()
        val setBlockMark = SetBlockMark(marks, stoneOnlyRules)

        for (material in listOf("chest", "sand")) {
            assertEquals(SetBlockMarkResult.IneligibleMaterial, setBlockMark(position, material, attribution))
        }

        assertEquals(0, marks.setCalls)
    }

    @Test
    fun batchEligibilityAndCompletenessAreCheckedBeforeWritingAnyPosition() {
        val counterpart = position.copy(z = position.z + 1)
        val snapshot = BlockMarkBatchSnapshot(mapOf(position to null, counterpart to null), canWrite = true)
        val batches = RecordingBlockMarkBatches()
        val commit = CommitBlockMarkBatch(batches)
        val eligible = BlockMarkBatchChange("stone", BlockMark("stone", attribution))
        val unsupported = BlockMarkBatchChange("chest", BlockMark("chest", attribution))

        assertEquals(
            BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.INCOMPLETE_OBJECT),
            commit(snapshot, mapOf(position to eligible), stoneOnlyRules),
        )
        assertEquals(
            BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.INELIGIBLE_MATERIAL),
            commit(snapshot, mapOf(position to eligible, counterpart to unsupported), stoneOnlyRules),
        )
        assertEquals(emptyList<Map<BlockPosition, BlockMarkBatchChange>>(), batches.writes)

        val changes = mapOf(position to eligible, counterpart to eligible)
        assertEquals(BlockMarkBatchWriteResult.Applied, commit(snapshot, changes, stoneOnlyRules))
        assertEquals(listOf(changes), batches.writes)
    }

    @Test
    fun conditionalMarkEditsUseTheSameEligibilityAsPlacement() {
        val marks = RecordingBlockMarks()
        val setBlockMark = SetBlockMark(marks, stoneOnlyRules)
        val old = BlockMark("glass", attribution)

        assertEquals(
            BlockMarkEditResult.IneligibleMaterial(CreativeMaterialDenialReason.UNVERIFIED_MATERIAL),
            setBlockMark(position, "chest", attribution, old),
        )
        assertEquals(
            BlockMarkEditResult.IneligibleMaterial(CreativeMaterialDenialReason.NOT_CONFIGURED),
            setBlockMark(position, "diamond_ore", attribution, old),
        )
        assertEquals(0, marks.editCalls)

        assertEquals(BlockMarkEditResult.RecordChanged, setBlockMark(position, "stone", attribution, old))
        assertEquals(1, marks.editCalls)
    }

    @Test
    fun breakPolicyNeverGrantsRewardsForMarkedBlocks() {
        val marked = BlockMarkReadResult.Marked(BlockMark("stone", attribution))
        val protected = BlockRules.of(MarkedBlockBreakPolicy.PROTECT, setOf(CreativeBlockMaterial.STONE))
        val dismantle =
            BlockRules.of(MarkedBlockBreakPolicy.DISMANTLE_WITHOUT_REWARDS, setOf(CreativeBlockMaterial.STONE))

        assertEquals(
            BlockBreakResult.Protected,
            BlockBreakDecision.decide(PlayerMode.SURVIVAL, protected, marked, false),
        )
        assertEquals(
            BlockBreakResult.DismantleWithoutRewards,
            BlockBreakDecision.decide(PlayerMode.SURVIVAL, protected, marked, true),
        )
        assertEquals(
            BlockBreakResult.DismantleWithoutRewards,
            BlockBreakDecision.decide(PlayerMode.SURVIVAL, dismantle, marked, false),
        )
        assertEquals(
            BlockBreakResult.DismantleWithoutRewards,
            BlockBreakDecision.decide(PlayerMode.CREATIVE, protected, marked, false),
        )
    }

    @Test
    fun unavailableAndMismatchedOriginsFailClosedAndStopWholeEffects() {
        val mismatch = BlockMarkReadResult.MaterialMismatch(BlockMark("stone", attribution))
        val candidates = listOf(BlockMarkReadResult.Unmarked, mismatch)

        assertEquals(
            BlockBreakResult.Protected,
            BlockBreakDecision.decide(PlayerMode.SURVIVAL, stoneOnlyRules, mismatch, true),
        )
        assertEquals(
            BlockBreakResult.Protected,
            BlockBreakDecision.decide(PlayerMode.SURVIVAL, stoneOnlyRules, BlockMarkReadResult.Unavailable, true),
        )
        assertTrue(BlockEffectGuard.shouldCancel(candidates))
        assertTrue(BlockEffectGuard.shouldCancel(listOf(BlockMarkReadResult.Unavailable)))
        assertFalse(BlockEffectGuard.shouldCancel(listOf(BlockMarkReadResult.Unmarked)))
    }

    @Test
    fun worldAndSignedCoordinatesArePartOfPositionIdentity() {
        val otherWorld = WorldId(UUID.fromString("c9bb189e-8bf9-3888-9912-ace4e6543002"))

        assertEquals(BlockPosition(world, -17, -64, 32), position)
        assertFalse(position == BlockPosition(otherWorld, -17, -64, 32))
        assertFalse(position == BlockPosition(world, -17, -63, 32))
    }

    @Test
    fun replacementClearsReadableStaleMarksAndPreservesUnknownData() {
        val mark = BlockMark("stone", attribution)

        assertEquals(
            OrdinaryReplacementResult.ClearPreviousMark(mark),
            OrdinaryReplacementDecision.decide(BlockMarkReadResult.MaterialMismatch(mark)),
        )
        assertEquals(
            OrdinaryReplacementResult.DenyUnavailable,
            OrdinaryReplacementDecision.decide(BlockMarkReadResult.Unavailable),
        )
    }

    private class RecordingBlockMarks : BlockMarks {
        var setCalls = 0
        var clearCalls = 0
        var editCalls = 0

        override fun read(
            position: BlockPosition,
            observedMaterialKey: String,
        ): BlockMarkReadResult = BlockMarkReadResult.Unmarked

        override fun setBlockMark(
            position: BlockPosition,
            observedMaterialKey: String,
            attribution: BlockAttribution,
        ): StoredMarkSetResult {
            setCalls += 1
            return StoredMarkSetResult.Marked
        }

        override fun editBlockMark(
            position: BlockPosition,
            observedMaterialKey: String,
            expectedMark: BlockMark?,
            edit: BlockMarkEdit,
        ): BlockMarkEditResult.Stored {
            editCalls += 1
            return BlockMarkEditResult.RecordChanged
        }

        override fun clearBlockMark(
            position: BlockPosition,
            expectedMaterialKey: String,
        ): ClearBlockMarkResult {
            clearCalls += 1
            return ClearBlockMarkResult.Cleared
        }

        override fun recordPlacement(
            position: BlockPosition,
            observedMaterialKey: String,
            attribution: BlockAttribution,
            expectedMark: BlockMark?,
        ): StoredMarkSetResult = error("Unexpected placement write")

        override fun clearBlockMark(
            position: BlockPosition,
            expectedMark: BlockMark,
        ): ClearBlockMarkResult = error("Unexpected conditional clear")
    }

    private class RecordingBlockMarkBatches : BlockMarkBatches {
        val writes = mutableListOf<Map<BlockPosition, BlockMarkBatchChange>>()

        override fun readBatch(positions: List<BlockPosition>) = error("Unexpected batch read")

        override fun writeBatch(
            snapshot: BlockMarkBatchSnapshot,
            changes: Map<BlockPosition, BlockMarkBatchChange>,
        ): BlockMarkBatchWriteResult {
            writes += changes
            return BlockMarkBatchWriteResult.Applied
        }
    }
}
