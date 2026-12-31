// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.position

import org.bukkit.Chunk
import org.bukkit.block.Block
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import ru.h1karo.sharecontrol.core.context.WorldId

private const val CHUNK_WIDTH = 16

internal fun chunkIndex(blockCoordinate: Int): Int = Math.floorDiv(blockCoordinate, CHUNK_WIDTH)

internal fun Block.position(): BlockPosition = BlockPosition(WorldId(world.uid), x, y, z)

internal fun chunkPosition(position: BlockPosition): ChunkPosition =
    ChunkPosition(position.world, chunkIndex(position.x), chunkIndex(position.z))

internal fun Chunk.chunkPosition(): ChunkPosition = ChunkPosition(WorldId(world.uid), x, z)
