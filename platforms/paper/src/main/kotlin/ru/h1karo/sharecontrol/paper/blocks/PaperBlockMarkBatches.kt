// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.Server
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.blocks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatchChange
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatchRejection
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatchWriteResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import java.io.IOException

/** Coordinates complete mark snapshots and conditional writes across the affected positions. */
internal class PaperBlockMarkBatches(
    plugin: JavaPlugin,
    private val server: Server,
) : BlockMarkBatches {
    private val keyFactory = BlockMarkKeyFactory(plugin)
    private val records = ChunkMarkData()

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
                    readLoadedBatch(positions)
                } catch (_: RuntimeException) {
                    BlockMarkBatchReadResult.Rejected(BlockMarkBatchRejection.UNAVAILABLE)
                }
            }
        }

    override fun writeBatch(
        snapshot: BlockMarkBatchSnapshot,
        changes: Map<BlockPosition, BlockMarkBatchChange>,
    ): BlockMarkBatchWriteResult {
        if (changes.isEmpty() || changes.keys != snapshot.marks.keys) {
            return BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.INCOMPLETE_OBJECT)
        }

        return try {
            writeLoadedBatch(snapshot, changes)
        } catch (_: IOException) {
            BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.UNAVAILABLE)
        } catch (_: RuntimeException) {
            BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.UNAVAILABLE)
        }
    }

    private fun readLoadedBatch(positions: List<BlockPosition>): BlockMarkBatchReadResult {
        val positionsByChunk = positions.groupBy(::chunkPosition)
        val marks = mutableMapOf<BlockPosition, BlockMark?>()
        for ((chunk, parts) in positionsByChunk) {
            val chunkMarks =
                readChunkMarks(chunk, parts)
                    ?: return BlockMarkBatchReadResult.Rejected(BlockMarkBatchRejection.UNAVAILABLE)
            marks.putAll(chunkMarks)
        }

        val snapshot = BlockMarkBatchSnapshot(marks, canWrite = positionsByChunk.size == 1)
        return BlockMarkBatchReadResult.Available(snapshot)
    }

    private fun readChunkMarks(
        chunk: MarkChunk,
        parts: List<BlockPosition>,
    ): Map<BlockPosition, BlockMark?>? {
        val world = server.getWorld(chunk.world.value)
        val storage =
            world
                ?.takeIf { parts.all { part -> part.y in it.minHeight until it.maxHeight } }
                ?.let { markContainer(it, chunk) }
                ?: return null
        return readPartMarks(storage, parts)
    }

    private fun readPartMarks(
        container: PersistentDataContainer,
        parts: List<BlockPosition>,
    ): Map<BlockPosition, BlockMark?>? {
        return parts.associateWith { part ->
            when (val record = records.read(container, keyFactory.forPosition(part))) {
                ChunkMarkData.StoredRecord.Empty -> null
                is ChunkMarkData.StoredRecord.Available -> record.mark
                ChunkMarkData.StoredRecord.Unavailable -> return null
            }
        }
    }

    private fun writeLoadedBatch(
        snapshot: BlockMarkBatchSnapshot,
        changes: Map<BlockPosition, BlockMarkBatchChange>,
    ): BlockMarkBatchWriteResult {
        val current =
            when (val read = readLoadedBatch(changes.keys.toList())) {
                is BlockMarkBatchReadResult.Available -> read.snapshot
                is BlockMarkBatchReadResult.Rejected -> return BlockMarkBatchWriteResult.Rejected(read.reason)
            }

        return when {
            current.marks != snapshot.marks -> {
                BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.CONFLICTING_MARK)
            }

            !finalMaterialsMatch(current, changes) -> {
                BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.MATERIAL_CHANGED)
            }

            else -> {
                applyChanges(current, changes)
            }
        }
    }

    private fun applyChanges(
        snapshot: BlockMarkBatchSnapshot,
        changes: Map<BlockPosition, BlockMarkBatchChange>,
    ): BlockMarkBatchWriteResult {
        val updates = changes.filter { (position, change) -> change.mark != snapshot.marks[position] }
        return when {
            updates.isEmpty() -> BlockMarkBatchWriteResult.Unchanged
            !snapshot.canWrite -> BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.CROSS_CHUNK_WRITE)
            else -> writeChunkMarks(updates)
        }
    }

    private fun writeChunkMarks(updates: Map<BlockPosition, BlockMarkBatchChange>): BlockMarkBatchWriteResult {
        val chunk = chunkPosition(updates.keys.first())
        val container =
            server.getWorld(chunk.world.value)?.let { markContainer(it, chunk) }
                ?: return BlockMarkBatchWriteResult.Rejected(BlockMarkBatchRejection.UNAVAILABLE)
        val byKey =
            updates.entries.associate { (position, change) ->
                keyFactory.forPosition(position) to change.mark
            }
        return writeChunkMarkBatch(container, byKey)
    }

    private fun finalMaterialsMatch(
        current: BlockMarkBatchSnapshot,
        changes: Map<BlockPosition, BlockMarkBatchChange>,
    ): Boolean =
        changes.all { (position, change) ->
            val world = server.getWorld(position.world.value) ?: return@all false
            val block = world.getBlockAt(position.x, position.y, position.z)
            val actualMaterial = block.type.key.key
            val mark = change.mark
            // An unchanged record may be stale. Retain its bytes without endorsing it as a new mark.
            val preserved = mark == current.marks[position]
            actualMaterial == change.expectedMaterialKey &&
                (preserved || mark == null || mark.materialKey == actualMaterial)
        }
}
