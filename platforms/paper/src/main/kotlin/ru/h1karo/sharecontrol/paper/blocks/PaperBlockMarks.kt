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
import ru.h1karo.sharecontrol.core.blocks.BlockMark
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
            writeForMaterial(position, observedMaterialKey) { container, key ->
                records.setBlockMark(container, key, observedMaterialKey, attribution)
            }

        override fun recordPlacement(
            position: BlockPosition,
            observedMaterialKey: String,
            attribution: BlockAttribution,
            expectedMark: BlockMark?,
        ): StoredMarkSetResult =
            writeForMaterial(position, observedMaterialKey) { container, key ->
                records.recordPlacement(container, key, observedMaterialKey, attribution, expectedMark)
            }

        override fun clearBlockMark(
            position: BlockPosition,
            expectedMaterialKey: String,
        ): ClearBlockMarkResult =
            clear(position) { container, key ->
                records.clearBlockMark(container, key, expectedMaterialKey)
            }

        override fun clearBlockMark(
            position: BlockPosition,
            expectedMark: BlockMark,
        ): ClearBlockMarkResult =
            clear(position) { container, key ->
                records.clearBlockMark(container, key, expectedMark)
            }

        private fun clear(
            position: BlockPosition,
            remove: (PersistentDataContainer, NamespacedKey) -> ClearBlockMarkResult,
        ): ClearBlockMarkResult =
            try {
                val container = container(position) ?: return ClearBlockMarkResult.Unavailable
                remove(container, keyFactory.forPosition(position))
            } catch (_: RuntimeException) {
                ClearBlockMarkResult.Unavailable
            }

        private fun container(position: BlockPosition): PersistentDataContainer? {
            val world: World = server.getWorld(position.world.value) ?: return null
            return container(world, position)
        }

        private fun container(
            world: World,
            position: BlockPosition,
        ): PersistentDataContainer? {
            val chunkX = Math.floorDiv(position.x, CHUNK_WIDTH)
            val chunkZ = Math.floorDiv(position.z, CHUNK_WIDTH)
            return world
                .takeIf { it.isChunkLoaded(chunkX, chunkZ) }
                ?.getChunkAt(chunkX, chunkZ)
                ?.persistentDataContainer
        }

        private fun writeForMaterial(
            position: BlockPosition,
            observedMaterialKey: String,
            write: (PersistentDataContainer, NamespacedKey) -> StoredMarkSetResult,
        ): StoredMarkSetResult =
            try {
                val world = server.getWorld(position.world.value) ?: return StoredMarkSetResult.Unavailable
                val container = container(world, position) ?: return StoredMarkSetResult.Unavailable
                val materialKey =
                    world
                        .getBlockAt(position.x, position.y, position.z)
                        .type.key.key
                if (materialKey == observedMaterialKey) {
                    write(container, keyFactory.forPosition(position))
                } else {
                    StoredMarkSetResult.MaterialChanged
                }
            } catch (_: RuntimeException) {
                StoredMarkSetResult.Unavailable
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
