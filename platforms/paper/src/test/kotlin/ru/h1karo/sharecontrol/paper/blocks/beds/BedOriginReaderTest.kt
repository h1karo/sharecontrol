// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.beds

import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Bed
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.position.position
import ru.h1karo.sharecontrol.paper.blocks.testing.blockProxy
import java.util.UUID

internal class BedOriginReaderTest {
    private val id = UUID.randomUUID()
    private val world = blockProxy(World::class.java) { if (it == "getUID") id else error(it) }
    private val head = half(16, Bed.Part.HEAD) { foot }
    private val foot: Block = half(15, Bed.Part.FOOT) { head }
    private var reads = 0
    private val batches =
        blockProxy(BlockMarkBatches::class.java) { method ->
            check(method == "readBatch")
            reads++
            val marks = mapOf(foot.position() to null, head.position() to null)
            BlockMarkBatchReadResult.Available(BlockMarkBatchSnapshot(marks, canWrite = false))
        }

    @Test
    fun eitherPendingHalfBlocksUseBeforeReadingAnOtherwiseUnmarkedPair() {
        var occupied: BlockPosition? = null
        val reader = BedOriginReader(batches, PendingBlockLookup { it == occupied })
        for (part in listOf(foot, head)) {
            occupied = part.position()
            assertEquals(BedOriginReader.Result.Unmarked, reader.inspect(foot))
            val before = reads
            assertEquals(BedOriginReader.Access.DENIED, reader.evaluateUnmarkedAccess(foot))
            assertEquals(BedOriginReader.Access.DENIED, reader.evaluateUnmarkedAccess(head))
            assertEquals(before, reads)
        }

        occupied = null
        assertEquals(BedOriginReader.Access.ALLOWED, reader.evaluateUnmarkedAccess(foot))
        assertEquals(BedOriginReader.Access.ALLOWED, reader.evaluateUnmarkedAccess(head))
    }

    @Test
    fun accessChecksTheClickedHalfFirstAndReadsOnlyAfterBothAreFree() {
        var occupied: BlockPosition? = head.position()
        val checked = mutableListOf<BlockPosition>()
        val pending =
            PendingBlockLookup {
                assertEquals(0, reads)
                checked += it
                it == occupied
            }
        val reader = BedOriginReader(batches, pending)

        assertEquals(BedOriginReader.Access.DENIED, reader.evaluateUnmarkedAccess(head))
        assertEquals(listOf(head.position()), checked)
        assertEquals(0, reads)

        occupied = null
        assertEquals(BedOriginReader.Access.ALLOWED, reader.evaluateUnmarkedAccess(foot))
        assertEquals(listOf(head.position(), foot.position(), head.position()), checked)
        assertEquals(1, reads)
    }

    private fun half(
        x: Int,
        part: Bed.Part,
        relative: () -> Block,
    ): Block {
        val data =
            blockProxy(Bed::class.java) { method ->
                when (method) {
                    "getPart" -> part
                    "getFacing" -> BlockFace.EAST
                    else -> error(method)
                }
            }
        return blockProxy(Block::class.java) { method ->
            when (method) {
                "getType" -> Material.WHITE_BED
                "getBlockData" -> data
                "getRelative" -> relative()
                "getWorld" -> world
                "getX" -> x
                "getY", "getZ" -> 0
                else -> error(method)
            }
        }
    }
}
