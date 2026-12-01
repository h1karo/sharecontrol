// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.google.inject.Inject
import org.bukkit.NamespacedKey
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.blocks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.ClearBlockMarkResult
import ru.h1karo.sharecontrol.core.blocks.StoredMarkSetResult

/** Resolves block positions to chunk PDC records and checks the live material before writes. */
internal class PaperBlockMarks
    @Inject
    constructor(
        plugin: JavaPlugin,
        private val server: Server,
    ) : BlockMarks {
        private val keyFactory = BlockMarkKeyFactory(plugin)
        private val records = ChunkBlockMarkRecords()

        override fun read(
            position: BlockPosition,
            observedMaterialKey: String,
        ): BlockMarkReadResult =
            try {
                val container = container(position) ?: return BlockMarkReadResult.Unavailable
                records.read(container, keyFactory.forPosition(position), observedMaterialKey)
            } catch (_: RuntimeException) {
                BlockMarkReadResult.Unavailable
            }

        override fun setBlockMark(
            position: BlockPosition,
            observedMaterialKey: String,
            attribution: BlockAttribution,
        ): StoredMarkSetResult =
            try {
                val world = server.getWorld(position.world.value) ?: return StoredMarkSetResult.Unavailable
                val chunkX = Math.floorDiv(position.x, CHUNK_WIDTH)
                val chunkZ = Math.floorDiv(position.z, CHUNK_WIDTH)
                if (!world.isChunkLoaded(chunkX, chunkZ)) {
                    return StoredMarkSetResult.Unavailable
                }

                if (world
                        .getBlockAt(position.x, position.y, position.z)
                        .type.key.key != observedMaterialKey
                ) {
                    return StoredMarkSetResult.MaterialChanged
                }

                val container = container(position) ?: return StoredMarkSetResult.Unavailable
                records.setBlockMark(container, keyFactory.forPosition(position), observedMaterialKey, attribution)
            } catch (_: RuntimeException) {
                StoredMarkSetResult.Unavailable
            }

        override fun clearBlockMark(
            position: BlockPosition,
            expectedMaterialKey: String,
        ): ClearBlockMarkResult =
            try {
                val container = container(position) ?: return ClearBlockMarkResult.Unavailable
                records.clearBlockMark(container, keyFactory.forPosition(position), expectedMaterialKey)
            } catch (_: RuntimeException) {
                ClearBlockMarkResult.Unavailable
            }

        private fun container(position: BlockPosition): PersistentDataContainer? {
            val world: World = server.getWorld(position.world.value) ?: return null
            val chunkX = Math.floorDiv(position.x, CHUNK_WIDTH)
            val chunkZ = Math.floorDiv(position.z, CHUNK_WIDTH)
            return world
                .takeIf { it.isChunkLoaded(chunkX, chunkZ) }
                ?.getChunkAt(chunkX, chunkZ)
                ?.persistentDataContainer
        }

        private companion object {
            const val CHUNK_WIDTH = 16
        }
    }

private class BlockMarkKeyFactory(
    private val plugin: JavaPlugin,
) {
    fun forPosition(position: BlockPosition): NamespacedKey =
        NamespacedKey(
            plugin,
            "block_mark_${position.x}_${position.y}_${position.z}",
        )
}
