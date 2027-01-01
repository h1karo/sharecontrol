// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.marks

import com.google.inject.Inject
import org.bukkit.Server
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchChange
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchRejection
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteException
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteResult
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.paper.blocks.diagnostics.MarkStorageDiagnostics
import ru.h1karo.sharecontrol.paper.blocks.marks.chunk.BlockMarkKeyFactory
import ru.h1karo.sharecontrol.paper.blocks.marks.chunk.ChunkBlockMarkBatchWrite
import ru.h1karo.sharecontrol.paper.blocks.marks.chunk.ChunkMarkData
import ru.h1karo.sharecontrol.paper.blocks.marks.chunk.markContainer
import ru.h1karo.sharecontrol.paper.blocks.position.ChunkPosition
import ru.h1karo.sharecontrol.paper.blocks.position.chunkPosition

/** Coordinates complete mark snapshots and conditional writes across the affected positions. */
internal class PaperBlockMarkBatches
    @Inject
    constructor(
        private val plugin: JavaPlugin,
        private val server: Server,
    ) : BlockMarkBatches {
        private val keyFactory = BlockMarkKeyFactory(plugin)
        private val records = ChunkMarkData()
        private val readFailures = MarkStorageDiagnostics()

        @Suppress("TooGenericExceptionCaught")
        override fun readBatch(positions: List<BlockPosition>): BlockMarkBatchReadResult =
            when {
                positions.isEmpty() -> {
                    BlockMarkBatchReadResult.Rejected(BlockMarkBatchRejection.INCOMPLETE_OBJECT)
                }

                positions.toSet().size != positions.size -> {
                    BlockMarkBatchReadResult.Rejected(BlockMarkBatchRejection.DUPLICATE_POSITION)
                }

                else -> {
                    try {
                        val records = readLoadedBatch(positions)
                        if (records == null) {
                            BlockMarkBatchReadResult.Rejected(BlockMarkBatchRejection.UNAVAILABLE)
                        } else {
                            BlockMarkBatchReadResult.Available(records.snapshot())
                        }
                    } catch (failure: RuntimeException) {
                        readFailures.report(plugin.logger, "read marks at ${positions.first()}", failure)
                        BlockMarkBatchReadResult.Rejected(BlockMarkBatchRejection.UNAVAILABLE)
                    }
                }
            }

        @Suppress("TooGenericExceptionCaught")
        @Throws(BlockMarkBatchWriteException::class)
        override fun writeBatch(
            snapshot: BlockMarkBatchSnapshot,
            changes: Map<BlockPosition, BlockMarkBatchChange>,
        ): BlockMarkBatchWriteResult {
            val requested = changes.toMap()
            if (requested.isEmpty() || requested.keys != snapshot.marks.keys) {
                return BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.INCOMPLETE_OBJECT)
            }

            return try {
                writeLoadedBatch(snapshot, requested)
            } catch (failure: BlockMarkBatchWriteException) {
                throw failure
            } catch (failure: RuntimeException) {
                throw BlockMarkBatchWriteException(BlockMarkBatchWriteException.Guarantee.UNCHANGED, failure)
            }
        }

        private class Loaded(
            val records: Map<BlockPosition, ChunkMarkData.StoredRecord.Available?>,
            val singleChunk: Boolean,
        ) {
            fun snapshot() = BlockMarkBatchSnapshot(records.mapValues { it.value?.mark }, singleChunk)
        }

        private fun readLoadedBatch(positions: List<BlockPosition>): Loaded? {
            val positionsByChunk = positions.groupBy(::chunkPosition)
            val loaded = mutableMapOf<BlockPosition, ChunkMarkData.StoredRecord.Available?>()
            for ((chunk, parts) in positionsByChunk) {
                val records = findStorage(chunk, parts)?.let { readParts(it, parts) } ?: return null
                loaded.putAll(records)
            }

            return Loaded(loaded, positionsByChunk.size == 1)
        }

        private fun findStorage(
            chunk: ChunkPosition,
            parts: List<BlockPosition>,
        ): PersistentDataContainer? {
            val world = server.getWorld(chunk.world.value) ?: return null
            val heights = world.minHeight until world.maxHeight
            return if (parts.all { it.y in heights }) markContainer(world, chunk) else null
        }

        private fun readParts(
            storage: PersistentDataContainer,
            parts: List<BlockPosition>,
        ): Map<BlockPosition, ChunkMarkData.StoredRecord.Available?>? {
            return parts.associateWith { part ->
                when (val record = records.read(storage, keyFactory.forPosition(part))) {
                    ChunkMarkData.StoredRecord.Empty -> null
                    is ChunkMarkData.StoredRecord.Available -> record
                    ChunkMarkData.StoredRecord.Unavailable -> return null
                }
            }
        }

        private fun writeLoadedBatch(
            snapshot: BlockMarkBatchSnapshot,
            changes: Map<BlockPosition, BlockMarkBatchChange>,
        ): BlockMarkBatchWriteResult {
            val loaded = checkNotNull(readLoadedBatch(changes.keys.toList())) { "Cannot read complete batch" }
            val current = loaded.snapshot()
            if (current.marks != snapshot.marks) {
                return BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.CONFLICTING_MARK)
            }

            val mismatch = findMaterialMismatch(current, changes)
            return when {
                mismatch != null -> BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.MATERIAL_CHANGED)
                !current.canWrite || !snapshot.canWrite -> verifyReadOnly(current, changes)
                else -> writeChunk(loaded, changes)
            }
        }

        private fun verifyReadOnly(
            current: BlockMarkBatchSnapshot,
            changes: Map<BlockPosition, BlockMarkBatchChange>,
        ): BlockMarkBatchWriteResult {
            val unchanged = changes.all { (position, change) -> change.mark == current.marks[position] }
            return if (unchanged) {
                BlockMarkBatchWriteResult.Unchanged
            } else {
                BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.CROSS_CHUNK_WRITE)
            }
        }

        private fun writeChunk(
            loaded: Loaded,
            changes: Map<BlockPosition, BlockMarkBatchChange>,
        ): BlockMarkBatchWriteResult {
            val chunk = chunkPosition(changes.keys.first())
            val write =
                ChunkBlockMarkBatchWrite {
                    val world = checkNotNull(server.getWorld(chunk.world.value))
                    checkNotNull(markContainer(world, chunk))
                }
            val entries =
                changes.mapValues { (position, change) ->
                    val key = keyFactory.forPosition(position)
                    ChunkBlockMarkBatchWrite.Entry(key, loaded.records.getValue(position), change.mark)
                }
            return write.write(entries)
        }

        private fun findMaterialMismatch(
            current: BlockMarkBatchSnapshot,
            changes: Map<BlockPosition, BlockMarkBatchChange>,
        ): BlockPosition? {
            for ((position, change) in changes) {
                val world = checkNotNull(server.getWorld(position.world.value))
                val block = world.getBlockAt(position.x, position.y, position.z)
                val actualMaterial = block.type.key.key
                val mark = change.mark
                // Preserve an unchanged stale record without endorsing it as a new mark.
                val newMark = mark?.takeUnless { it == current.marks[position] }
                val mismatchedNewMark = newMark != null && newMark.materialKey != actualMaterial
                if (actualMaterial != change.expectedMaterialKey || mismatchedNewMark) {
                    return position
                }
            }

            return null
        }
    }
