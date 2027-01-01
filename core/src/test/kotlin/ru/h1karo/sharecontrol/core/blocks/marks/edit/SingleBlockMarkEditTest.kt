// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks.edit

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEdit
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkWriteResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules
import ru.h1karo.sharecontrol.core.blocks.policy.BlockRules.MarkedBlockBreakPolicy
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeMaterialEligibility.CreativeMaterialDenialReason
import ru.h1karo.sharecontrol.core.context.WorldId
import java.util.UUID

internal class SingleBlockMarkEditTest {
    private val world = WorldId(UUID.fromString("a3bb189e-8bf9-3888-9912-ace4e6543002"))
    private val position = BlockPosition(world, -17, -64, 32)
    private val attribution = BlockAttribution(UUID.fromString("b8bb189e-8bf9-3888-9912-ace4e6543002"))
    private val stoneOnlyRules = BlockRules.of(MarkedBlockBreakPolicy.PROTECT, setOf(CreativeBlockMaterial.STONE))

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
            BlockMarkEditResult.Completed(BlockMarkWriteResult.Changed(null, BlockMark("stone", attribution))),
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

        val change = BlockMarkWriteResult.Changed(old.mark, BlockMark("stone", attribution))
        assertEquals(
            BlockMarkEditResult.Completed(change),
            setBlockMark(position, "stone", attribution, old, stoneOnlyRules),
        )
        assertEquals(1, marks.editCalls)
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
        ): BlockMarkWriteResult {
            editCalls += 1
            val previous = (expectedMark as? BlockMarks.Expected.Present)?.mark
            val builder = (edit as BlockMarkEdit.Mark).attribution
            return BlockMarkWriteResult.Changed(previous, BlockMark(observedMaterialKey, builder))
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
}
