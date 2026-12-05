// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.google.inject.Inject
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.data.Bisected
import org.bukkit.block.data.BlockData
import org.bukkit.block.data.type.Bed
import org.bukkit.block.data.type.Chest
import org.bukkit.block.data.type.Piston
import org.bukkit.block.data.type.Stairs
import org.bukkit.block.data.type.TechnicalPiston
import org.bukkit.block.data.type.TrapDoor
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.blocks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.BlockMarkEdit
import ru.h1karo.sharecontrol.core.blocks.BlockMarkEditResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.ClearBlockMarkResult
import ru.h1karo.sharecontrol.core.blocks.CreativeBlockMaterial
import ru.h1karo.sharecontrol.core.blocks.StoredMarkSetResult

/** Resolves block positions to chunk PDC records and checks the live material before writes. */
internal class PaperBlockMarks
    @Inject
    constructor(
        plugin: JavaPlugin,
        private val server: Server,
        private val pending: PendingBlockChanges,
    ) : BlockMarks {
        private val keyFactory = BlockMarkKeyFactory(plugin)
        private val records = ChunkBlockMarkRecords(::recordMayHaveMultiplePositions)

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
            writeForMaterial(
                position,
                observedMaterialKey,
                StoredMarkSetResult.Unavailable,
                StoredMarkSetResult.MaterialChanged,
            ) { container, key, _ ->
                records.setBlockMark(container, key, observedMaterialKey, attribution)
            }

        override fun editBlockMark(
            position: BlockPosition,
            observedMaterialKey: String,
            expectedMark: BlockMark?,
            edit: BlockMarkEdit,
        ): BlockMarkEditResult.Stored {
            if (pending.contains(position)) {
                return BlockMarkEditResult.RecordChanged
            }

            return writeForMaterial(
                position,
                observedMaterialKey,
                BlockMarkEditResult.Unavailable,
                BlockMarkEditResult.MaterialChanged,
            ) { container, key, block ->
                val liveMultipart = isKnownMultipart(observedMaterialKey) || block.blockData.hasMultiplePositions()
                val live = LiveBlockShape(observedMaterialKey, liveMultipart)
                records.editBlockMark(container, key, live, expectedMark, edit)
            }
        }

        override fun recordPlacement(
            position: BlockPosition,
            observedMaterialKey: String,
            attribution: BlockAttribution,
            expectedMark: BlockMark?,
        ): StoredMarkSetResult =
            writeForMaterial(
                position,
                observedMaterialKey,
                StoredMarkSetResult.Unavailable,
                StoredMarkSetResult.MaterialChanged,
            ) { container, key, _ ->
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

        private fun <T> writeForMaterial(
            position: BlockPosition,
            observedMaterialKey: String,
            unavailable: T,
            materialChanged: T,
            write: (PersistentDataContainer, NamespacedKey, Block) -> T,
        ): T =
            try {
                val world = server.getWorld(position.world.value) ?: return unavailable
                val container = container(world, position) ?: return unavailable
                val block = world.getBlockAt(position.x, position.y, position.z)
                if (block.type.key.key == observedMaterialKey) {
                    write(container, keyFactory.forPosition(position), block)
                } else {
                    materialChanged
                }
            } catch (_: RuntimeException) {
                unavailable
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

private fun isKnownMultipart(key: String): Boolean = CreativeBlockMaterial.fromKey(key)?.multipart == true

private fun recordMayHaveMultiplePositions(materialKey: String): Boolean {
    if (isKnownMultipart(materialKey)) {
        return true
    }

    val material = Material.matchMaterial(materialKey)?.takeIf(Material::isBlock)
    val data = material?.createBlockData()
    // The record holds no chest pairing or piston extension information.
    return when (data) {
        is Chest, is Piston -> true
        else -> data?.hasMultiplePositions() == true
    }
}

internal fun BlockData.hasMultiplePositions(): Boolean =
    when (this) {
        is Stairs, is TrapDoor -> false
        is Chest -> type != Chest.Type.SINGLE
        is Piston -> isExtended
        is Bed, is Bisected, is TechnicalPiston -> true
        else -> false
    }
