// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.access.ActionAccessResult.Denied.AccessDenialReason
import ru.h1karo.sharecontrol.core.blocks.actions.BlockBreakDecision
import ru.h1karo.sharecontrol.core.blocks.actions.BlockEffectGuard
import ru.h1karo.sharecontrol.core.blocks.actions.CreativePlacementDecision
import ru.h1karo.sharecontrol.core.blocks.actions.OrdinaryReplacementDecision
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEdit
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEditResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchChange
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchRejection
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteResult
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.batch.CommitBlockMarkBatch
import ru.h1karo.sharecontrol.core.blocks.marks.edit.ClearBlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.edit.SetBlockMark
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility.CreativeMaterialDenialReason
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.context.WorldId
import java.util.UUID

internal class BlockMarksTest {
    private val world = WorldId(UUID.fromString("a3bb189e-8bf9-3888-9912-ace4e6543002"))
    private val position = BlockPosition(world, -17, -64, 32)
    private val attribution = BlockAttribution(UUID.fromString("b8bb189e-8bf9-3888-9912-ace4e6543002"))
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

    @Test
    fun markWritesCheckEligibilityBeforeCallingStorage() {
        val marks = RecordingBlockMarks()
        val setBlockMark = SetBlockMark(marks)

        assertEquals(
            BlockMarkEditResult.IneligibleMaterial(
                CreativeMaterialEligibility.Denied(CreativeMaterialDenialReason.NOT_CONFIGURED),
            ),
            setBlockMark(position, "diamond_ore", attribution, BlockMarks.Expected.Absent, stoneOnlyRules),
        )
        assertEquals(0, marks.editCalls)
        assertEquals(
            BlockMarkEditResult.Changed(null, BlockMark("stone", attribution)),
            setBlockMark(position, "stone", attribution, BlockMarks.Expected.Absent, stoneOnlyRules),
        )
        assertEquals(1, marks.editCalls)
    }

    @Test
    fun singlePositionEditsLeaveMultipartMarksToTheBatchOperations() {
        val marks = RecordingBlockMarks()
        val rules = BlockRules.of(MarkedBlockBreakPolicy.PROTECT, setOf(CreativeBlockMaterial.WHITE_BED))

        val allowed = CreativeMaterialEligibility.Allowed(CreativeBlockMaterial.WHITE_BED)
        assertEquals(allowed, rules.evaluateCreativeMaterial("white_bed"))
        val setMark = SetBlockMark(marks)
        val absent = BlockMarks.Expected.Absent
        assertEquals(BlockMarkEditResult.MultiPosition, setMark(position, "white_bed", attribution, absent, rules))
        assertEquals(BlockMarkEditResult.MultiPosition, ClearBlockMark(marks)(position, "white_bed", absent))
        assertEquals(0, marks.editCalls)
        val bed = BlockMarks.Expected.Present(BlockMark("white_bed", attribution))
        assertEquals(BlockMarkEditResult.MultiPosition, ClearBlockMark(marks)(position, "stone", bed))
        assertEquals(0, marks.editCalls)
    }

    @Test
    fun singlePositionMarkRejectsStorageAndFallingBlockMaterials() {
        val marks = RecordingBlockMarks()
        val setBlockMark = SetBlockMark(marks)

        for (material in listOf("chest", "sand")) {
            val denied = CreativeMaterialEligibility.Denied(CreativeMaterialDenialReason.UNVERIFIED_MATERIAL)
            assertEquals(
                BlockMarkEditResult.IneligibleMaterial(denied),
                setBlockMark(position, material, attribution, BlockMarks.Expected.Absent, stoneOnlyRules),
            )
        }

        assertEquals(0, marks.editCalls)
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
        val setBlockMark = SetBlockMark(marks)
        val old = BlockMarks.Expected.Present(BlockMark("glass", attribution))

        assertEquals(
            BlockMarkEditResult.IneligibleMaterial(
                CreativeMaterialEligibility.Denied(CreativeMaterialDenialReason.UNVERIFIED_MATERIAL),
            ),
            setBlockMark(position, "chest", attribution, old, stoneOnlyRules),
        )
        assertEquals(
            BlockMarkEditResult.IneligibleMaterial(
                CreativeMaterialEligibility.Denied(CreativeMaterialDenialReason.NOT_CONFIGURED),
            ),
            setBlockMark(position, "diamond_ore", attribution, old, stoneOnlyRules),
        )
        assertEquals(0, marks.editCalls)

        val expected = BlockMarkEditResult.Changed(old.mark, BlockMark("stone", attribution))
        assertEquals(expected, setBlockMark(position, "stone", attribution, old, stoneOnlyRules))
        assertEquals(1, marks.editCalls)
    }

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

    @Test
    fun batchSnapshotOwnsTheOrderedRecordsIncludingEmptyPositions() {
        val other = position.copy(x = 0)
        val mark = BlockMark("stone", attribution)
        val source = linkedMapOf(position to mark, other to null)
        val snapshot = BlockMarkBatchSnapshot(source, canWrite = true)
        source.clear()

        assertEquals(listOf(position, other), snapshot.marks.keys.toList())
        assertEquals(mapOf(position to mark, other to null), snapshot.marks)
    }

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
            OrdinaryReplacementDecision.Result.ClearPreviousMark(mark),
            OrdinaryReplacementDecision.decide(BlockMarkReadResult.MaterialMismatch(mark)),
        )
        assertEquals(
            OrdinaryReplacementDecision.Result.DenyUnavailable,
            OrdinaryReplacementDecision.decide(BlockMarkReadResult.Unavailable),
        )
    }

    private class RecordingBlockMarks : BlockMarks {
        var editCalls = 0

        override fun read(
            position: BlockPosition,
            observedMaterialKey: String,
        ): BlockMarkReadResult = BlockMarkReadResult.Unmarked

        override fun editBlockMark(
            position: BlockPosition,
            observedMaterialKey: String,
            expectedMark: BlockMarks.Expected,
            edit: BlockMarkEdit,
        ): BlockMarkEditResult.Stored {
            editCalls += 1
            val previous = (expectedMark as? BlockMarks.Expected.Present)?.mark
            val builder = (edit as BlockMarkEdit.Mark).attribution
            return BlockMarkEditResult.Changed(previous, BlockMark(observedMaterialKey, builder))
        }

        override fun recordPlacement(
            position: BlockPosition,
            observedMaterialKey: String,
            attribution: BlockAttribution,
            expectedMark: BlockMarks.Expected,
        ): Unit = error("Unexpected placement write")

        override fun clearBlockMark(
            position: BlockPosition,
            expectedMark: BlockMark,
        ): Unit = error("Unexpected conditional clear")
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
