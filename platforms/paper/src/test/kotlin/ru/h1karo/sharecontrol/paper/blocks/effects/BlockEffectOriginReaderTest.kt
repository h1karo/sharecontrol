// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.effects

import org.bukkit.World
import org.bukkit.block.Block
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult.Unavailable
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.edit.InspectBlockMark
import ru.h1karo.sharecontrol.paper.blocks.beds.BedOriginReader
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.testing.blockProxy
import java.util.UUID

internal class BlockEffectOriginReaderTest {
    private val id = UUID.randomUUID()
    private var chunkChecks = 0
    private val world =
        blockProxy(World::class.java) { method ->
            when (method) {
                "getUID" -> id
                "getMinHeight" -> -64
                "getMaxHeight" -> 320
                "isChunkLoaded" -> recordChunkCheck()
                else -> error(method)
            }
        }

    private fun recordChunkCheck(): Boolean {
        chunkChecks++
        return false
    }

    @Test
    fun onlyInRangeFreePositionsMayCheckTheChunkAndUnloadedBlocksStayUnread() {
        val pending = PendingBlockLookup { it.y == -64 }
        val beds = BedOriginReader(blockProxy(BlockMarkBatches::class.java), pending)
        val inspect = InspectBlockMark(blockProxy(BlockMarks::class.java))
        val reader = BlockEffectOriginReader(inspect, pending, beds)
        val candidates = listOf(-65, -64, 319, 320).map(::block)
        assertEquals(listOf(Unavailable, Unavailable), reader.readWithinHeight(candidates))
        assertEquals(1, chunkChecks)

        assertEquals(List(4) { Unavailable }, candidates.map(reader::readCandidate))
        assertEquals(2, chunkChecks)
    }

    private fun block(y: Int): Block =
        blockProxy(Block::class.java) { method ->
            when (method) {
                "getWorld" -> world
                "getY" -> y
                "getX", "getZ" -> 0
                else -> error(method)
            }
        }
}
