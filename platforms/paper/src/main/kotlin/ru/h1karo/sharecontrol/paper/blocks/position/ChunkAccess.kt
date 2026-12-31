// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.position

import org.bukkit.World
import org.bukkit.block.Block

internal fun World.isLoaded(chunk: ChunkPosition): Boolean = isChunkLoaded(chunk.x, chunk.z)

internal fun World.isBlockChunkLoaded(
    x: Int,
    z: Int,
): Boolean = isChunkLoaded(chunkIndex(x), chunkIndex(z))

internal fun Block.isBlockChunkLoaded(): Boolean = world.isBlockChunkLoaded(x, z)
