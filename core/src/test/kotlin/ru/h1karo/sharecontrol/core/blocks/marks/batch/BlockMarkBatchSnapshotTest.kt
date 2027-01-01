// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks.batch

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import ru.h1karo.sharecontrol.core.context.WorldId
import java.util.UUID

internal class BlockMarkBatchSnapshotTest {
    private val world = WorldId(UUID.fromString("a3bb189e-8bf9-3888-9912-ace4e6543002"))
    private val position = BlockPosition(world, -17, -64, 32)
    private val attribution = BlockAttribution(UUID.fromString("b8bb189e-8bf9-3888-9912-ace4e6543002"))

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
}
