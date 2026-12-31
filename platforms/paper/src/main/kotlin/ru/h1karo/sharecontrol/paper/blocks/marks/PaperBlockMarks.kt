// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.marks

import com.google.inject.Inject
import org.bukkit.NamespacedKey
import org.bukkit.Server
import org.bukkit.block.Block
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
import ru.h1karo.sharecontrol.core.blocks.policy.CreativeBlockMaterial
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.diagnostics.MarkStorageDiagnostics
import ru.h1karo.sharecontrol.paper.blocks.marks.chunk.BlockMarkKeyFactory
import ru.h1karo.sharecontrol.paper.blocks.marks.chunk.ChunkBlockMarkRecords
import ru.h1karo.sharecontrol.paper.blocks.marks.chunk.ChunkBlockMarkRecords.LiveBlockShape
import ru.h1karo.sharecontrol.paper.blocks.marks.chunk.markContainer
import ru.h1karo.sharecontrol.paper.blocks.position.chunkPosition

/** Resolves block positions to chunk PDC records and checks the live material before writes. */
internal class PaperBlockMarks
    @Inject
    constructor(
        private val plugin: JavaPlugin,
        private val server: Server,
        private val pending: PendingBlockLookup,
    ) : BlockMarks {
        private val keyFactory = BlockMarkKeyFactory(plugin)
        private val records = ChunkBlockMarkRecords(::storedMaterialMayHaveMultiplePositions)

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
