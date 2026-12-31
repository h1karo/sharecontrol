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
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkConflictException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEdit
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEditResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkUnavailableException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial
import ru.h1karo.sharecontrol.core.context.WorldId

/** Resolves block positions to chunk PDC records and checks the live material before writes. */
internal class PaperBlockMarks
    @Inject
    constructor(
        private val plugin: JavaPlugin,
        private val server: Server,
        private val pending: PendingBlockChanges,
    ) : BlockMarks,
        BlockMarkBatches by PaperBlockMarkBatches(plugin, server) {
        private val keyFactory = BlockMarkKeyFactory(plugin)
        private val records = ChunkBlockMarkRecords(::recordMayHaveMultiplePositions)

        private val failures = MarkStorageDiagnostics()

        @Suppress("TooGenericExceptionCaught")
        override fun read(
            position: BlockPosition,
            observedMaterialKey: String,
        ): BlockMarkReadResult =
            try {
                val container = container(position) ?: return BlockMarkReadResult.Unavailable
                records.read(container, keyFactory.forPosition(position), observedMaterialKey)
            } catch (failure: RuntimeException) {
                failures.report(plugin.logger, "read mark at $position", failure)
                BlockMarkReadResult.Unavailable
            }

        @Throws(BlockMarkConflictException::class, BlockMarkUnavailableException::class)
        override fun editBlockMark(
            position: BlockPosition,
            observedMaterialKey: String,
            expectedMark: BlockMarks.Expected,
            edit: BlockMarkEdit,
        ): BlockMarkEditResult.Stored {
            if (pending.contains(position)) {
                throw BlockMarkConflictException(BlockMarkConflictException.Reason.CHANGE_PENDING)
            }

            return writeForMaterial(position, observedMaterialKey) { container, key, block ->
                val known = CreativeBlockMaterial.isMultipart(observedMaterialKey)
                val liveMultipart = known || block.blockData.hasMultiplePositions()
                val live = LiveBlockShape(observedMaterialKey, liveMultipart)
                records.editBlockMark(container, key, live, expectedMark, edit)
            }
        }

        @Throws(BlockMarkConflictException::class, BlockMarkUnavailableException::class)
        override fun recordPlacement(
            position: BlockPosition,
            observedMaterialKey: String,
            attribution: BlockAttribution,
            expectedMark: BlockMarks.Expected,
        ) {
            writeForMaterial(position, observedMaterialKey) { container, key, _ ->
                records.recordPlacement(container, key, observedMaterialKey, attribution, expectedMark)
            }
        }

        @Throws(BlockMarkConflictException::class, BlockMarkUnavailableException::class)
        override fun clearBlockMark(
            position: BlockPosition,
            expectedMark: BlockMark,
        ) {
            withStorage {
                val container = container(position) ?: throw BlockMarkUnavailableException()
                records.clearBlockMark(container, keyFactory.forPosition(position), expectedMark)
            }
        }

        private fun container(position: BlockPosition): PersistentDataContainer? {
            val world = server.getWorld(position.world.value) ?: return null
            return markContainer(world, chunkPosition(position))
        }

        private fun <T> writeForMaterial(
            position: BlockPosition,
            observedMaterialKey: String,
            write: (PersistentDataContainer, NamespacedKey, Block) -> T,
        ): T =
            withStorage {
                val world = server.getWorld(position.world.value) ?: throw BlockMarkUnavailableException()
                val container = markContainer(world, chunkPosition(position)) ?: throw BlockMarkUnavailableException()
                val block = world.getBlockAt(position.x, position.y, position.z)
                if (block.type.key.key != observedMaterialKey) {
                    throw BlockMarkConflictException(BlockMarkConflictException.Reason.MATERIAL_CHANGED)
                }

                write(container, keyFactory.forPosition(position), block)
            }

        @Suppress("TooGenericExceptionCaught")
        private fun <T> withStorage(write: () -> T): T =
            try {
                write()
            } catch (conflict: BlockMarkConflictException) {
                throw conflict
            } catch (failure: BlockMarkUnavailableException) {
                throw failure
            } catch (failure: RuntimeException) {
                throw BlockMarkUnavailableException(failure)
            }
    }

internal class BlockMarkKeyFactory(
    private val plugin: JavaPlugin,
) {
    fun forPosition(position: BlockPosition): NamespacedKey =
        NamespacedKey(
            plugin,
            "block_mark_${position.x}_${position.y}_${position.z}",
        )
}

private fun recordMayHaveMultiplePositions(materialKey: String): Boolean {
    if (CreativeBlockMaterial.isMultipart(materialKey)) {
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

internal data class MarkChunk(
    val world: WorldId,
    val x: Int,
    val z: Int,
)

internal fun chunkPosition(position: BlockPosition): MarkChunk =
    MarkChunk(position.world, Math.floorDiv(position.x, CHUNK_WIDTH), Math.floorDiv(position.z, CHUNK_WIDTH))

internal fun markContainer(
    world: World,
    chunk: MarkChunk,
): PersistentDataContainer? =
    world
        .takeIf { it.isChunkLoaded(chunk.x, chunk.z) }
        ?.getChunkAt(chunk.x, chunk.z)
        ?.persistentDataContainer

private const val CHUNK_WIDTH = 16
