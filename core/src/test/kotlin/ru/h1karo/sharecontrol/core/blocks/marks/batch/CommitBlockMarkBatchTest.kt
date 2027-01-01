// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks.batch

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial
import ru.h1karo.sharecontrol.core.context.WorldId
import java.util.UUID

internal class CommitBlockMarkBatchTest {
    private val world = WorldId(UUID.fromString("a3bb189e-8bf9-3888-9912-ace4e6543002"))
    private val position = BlockPosition(world, -17, -64, 32)
    private val attribution = BlockAttribution(UUID.fromString("b8bb189e-8bf9-3888-9912-ace4e6543002"))
    private val stoneOnlyRules = BlockRules.of(MarkedBlockBreakPolicy.PROTECT, setOf(CreativeBlockMaterial.STONE))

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
    fun eligibleCommitPropagatesTheUnconfirmedWriteAndItsRecoveryEvidence() {
        val batches = RecordingBlockMarkBatches()
        val commit = CommitBlockMarkBatch(batches)
        val snapshot = BlockMarkBatchSnapshot(mapOf(position to null), canWrite = true)
        val changes = mapOf(position to BlockMarkBatchChange("stone", BlockMark("stone", attribution)))
        val cause = IllegalStateException("write")
        val failure = BlockMarkBatchWriteException(BlockMarkBatchWriteException.Guarantee.UNCONFIRMED, cause)
        failure.addSuppressed(IllegalStateException("rollback"))
        batches.failure = failure

        assertSame(failure, assertThrows<BlockMarkBatchWriteException> { commit(snapshot, changes, stoneOnlyRules) })
        assertEquals(listOf(changes), batches.writes)
    }

    private class RecordingBlockMarkBatches : BlockMarkBatches {
        var failure: BlockMarkBatchWriteException? = null
        val writes = mutableListOf<Map<BlockPosition, BlockMarkBatchChange>>()

        override fun readBatch(positions: List<BlockPosition>) = error("Unexpected batch read")

        override fun writeBatch(
            snapshot: BlockMarkBatchSnapshot,
            changes: Map<BlockPosition, BlockMarkBatchChange>,
        ): BlockMarkBatchWriteResult {
            writes += changes
            failure?.let { throw it }
            return BlockMarkBatchWriteResult.Applied
        }
    }
}
