// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.position

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import ru.h1karo.sharecontrol.core.context.WorldId
import java.util.UUID

internal class BlockPositionsTest {
    @Test
    fun signedEdgesKeepBothAxesAndWorldIdentity() {
        val edges = mapOf(-17 to -2, -16 to -1, -1 to -1, 0 to 0, 15 to 0, 16 to 1)
        val world = WorldId(UUID(0, 1))
        val other = WorldId(UUID(0, 2))
        for ((x, chunkX) in edges) {
            for ((z, chunkZ) in edges) {
                val block = BlockPosition(world, x, y = -1, z = z)
                val chunk = chunkPosition(block)
                assertEquals(ChunkPosition(world, chunkX, chunkZ), chunk)
                assertEquals(chunk, chunkPosition(block.copy(y = 255)))
                assertNotEquals(chunk, chunkPosition(block.copy(world = other)))
            }
        }
    }
}
