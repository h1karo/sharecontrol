// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.mining

import com.destroystokyo.paper.event.server.ServerTickEndEvent
import org.bukkit.Chunk
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchChange
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchSnapshot
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteException
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteResult
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.paper.blocks.beds.BedStructure
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.diagnostics.MarkStorageDiagnostics
import ru.h1karo.sharecontrol.paper.blocks.marks.chunk.BlockMarkCodec
import ru.h1karo.sharecontrol.paper.blocks.marks.chunk.ChunkMarkData
import ru.h1karo.sharecontrol.paper.blocks.position.ChunkPosition
import ru.h1karo.sharecontrol.paper.blocks.position.chunkIndex
import ru.h1karo.sharecontrol.paper.blocks.position.chunkPosition
import ru.h1karo.sharecontrol.paper.blocks.position.isLoaded
import ru.h1karo.sharecontrol.paper.blocks.position.position
import kotlin.math.abs

/** Keep the dismantled revision with its chunk without holding a ticket while records are unreadable. */
internal class BedMarkCleanup(
    pluginProvider: () -> JavaPlugin,
    private val batches: BlockMarkBatches,
    private val pending: PendingBlockLookup,
) : Listener {
    private val plugin by lazy(pluginProvider)
    private val failures = MarkStorageDiagnostics()
    private val records = ChunkMarkData()
    private val prefix by lazy { NamespacedKey(plugin, "bed_cleanup_") }
    private val active = mutableSetOf<ChunkPosition>()
    private var retrying = false

    fun trackLoaded() {
        plugin.server.worlds.forEach { world -> world.loadedChunks.forEach(::track) }
    }

    private fun snapshot(blocks: List<Block>): BlockMarkBatchSnapshot? {
        val read = batches.readBatch(blocks.map(Block::position))
        return (read as? BlockMarkBatchReadResult.Available)?.snapshot
    }

    enum class Outcome { CLEARED, INTACT, UNCONFIRMED }

    /** Only an intact failed batch permits the caller to put both halves back. */
    fun clear(
        blocks: List<Block>,
        mark: BlockMark,
        retireCounterpart: Boolean,
    ): Outcome {
        val current = snapshot(blocks) ?: return Outcome.INTACT
        // Only a vetoed counterpart can survive the break. A confirmed removal makes any refill a new edit.
        val counterpart = blocks.last()
        if (retireCounterpart && current.marks[counterpart.position()] == mark && counterpart.isOrphanOf(blocks)) {
            counterpart.setType(Material.AIR, false)
        }

        // A refill may already have its own revision. Clear only the dismantled pair's records.
        val changes =
            blocks.associate { block ->
                val position = block.position()
                val replacement = current.marks[position]?.takeUnless { it == mark }
                position to BlockMarkBatchChange(block.type.key.key, replacement)
            }
        return try {
            when (batches.writeBatch(current, changes)) {
                BlockMarkBatchWriteResult.Applied, BlockMarkBatchWriteResult.Unchanged -> Outcome.CLEARED
                is BlockMarkBatchWriteResult.Rejected -> Outcome.INTACT
            }
        } catch (failure: BlockMarkBatchWriteException) {
            failures.report(plugin.logger, "clear bed marks at ${current.marks.keys}", failure)
            when (failure.guarantee) {
                BlockMarkBatchWriteException.Guarantee.UNCONFIRMED -> Outcome.UNCONFIRMED
                else -> Outcome.INTACT
            }
        }
    }

    /** Release the reservation only after this attempt confirms its own complete cleanup intent. */
    @Suppress("TooGenericExceptionCaught")
    fun defer(
        publication: BedCleanupPublication,
        blocks: List<Block>,
        mark: BlockMark,
        retireCounterpart: Boolean,
    ): Boolean {
        val (first, second) = blocks
        val action = if (retireCounterpart) RETIRE_COUNTERPART else ""
        val suffix = "${first.x}_${first.y}_${first.z}_${second.x}_${second.z}$action"
        val key = NamespacedKey(plugin, "${prefix.key}${mark.revision}_$suffix")
        val confirmed =
            try {
                publication.publish(first.chunk.persistentDataContainer, key, BlockMarkCodec.encode(mark))
                true
            } catch (failure: BedCleanupPublication.Failure) {
                failures.report(plugin.logger, "publish bed cleanup $key", failure)
                failure.confirmed
            } catch (failure: RuntimeException) {
                failures.report(plugin.logger, "prepare bed cleanup $key", failure)
                false
            }

        if (confirmed) {
            active += chunkPosition(first.position())
            val notice = "Deferred cleanup of bed revision ${mark.revision} at ${first.position()}."
            failures.warnRetry(plugin.logger, notice)
        }

        return confirmed
    }

    @EventHandler
    fun onLoad(event: ChunkLoadEvent) = track(event.chunk)

    private fun track(chunk: Chunk) {
        if (keys(chunk).isNotEmpty()) {
            active += chunk.chunkPosition()
        }
    }

    private fun keys(chunk: Chunk): List<NamespacedKey> =
        chunk.persistentDataContainer.keys.filter { key ->
            key.namespace == prefix.namespace && key.key.startsWith(prefix.key)
        }

    @EventHandler
    @Suppress("TooGenericExceptionCaught")
    fun retry(event: ServerTickEndEvent) {
        if (event.tickNumber % RETRY_INTERVAL != 0 || retrying || active.isEmpty()) {
            return
        }

        retrying = true
        try {
            // Diagnostics may register another chunk or more work for the chunk being retried.
            for (position in active.toList()) {
                if (!plugin.isEnabled) {
                    break
                }

                active.remove(position)
                try {
                    retryLoaded(position)
                } catch (failure: RuntimeException) {
                    active += position
                    failures.report(plugin.logger, "read bed cleanup entries in $position", failure)
                }
            }
        } finally {
            retrying = false
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun retryLoaded(position: ChunkPosition) {
        val world = plugin.server.getWorld(position.world.value)
        if (world == null || !world.isLoaded(position)) {
            return
        }

        val chunk = world.getChunkAt(position.x, position.z)
        for (key in keys(chunk)) {
            if (!plugin.isEnabled || !chunk.isLoaded) {
                return
            }

            val retired =
                try {
                    retryEntry(chunk, key)
                } catch (failure: RuntimeException) {
                    failures.report(plugin.logger, "retry bed cleanup $key", failure)
                    false
                }

            if (!retired) {
                active += position
            }
        }
    }

    private fun retryEntry(
        chunk: Chunk,
        key: NamespacedKey,
    ): Boolean {
        val storage = chunk.persistentDataContainer
        val record = records.read(storage, key) as? ChunkMarkData.StoredRecord.Available
        val mark = record?.mark
        val blocks = parts(chunk, key, mark)
        if (blocks == null || mark?.revision == null || mark.materialKey != Material.WHITE_BED.key.key) {
            return false
        }

        val retireCounterpart = key.key.endsWith(RETIRE_COUNTERPART)
        val reserved = blocks.any { pending.contains(it.position()) }
        val outcome = if (reserved) null else clear(blocks, mark, retireCounterpart)
        if (outcome == Outcome.CLEARED) {
            val current = storage.get(key, PersistentDataType.BYTE_ARRAY)
            if (current.contentEquals(record.encoded)) {
                storage.remove(key)
            }
        }

        return !storage.has(key)
    }

    private fun parts(
        chunk: Chunk,
        key: NamespacedKey,
        mark: BlockMark?,
    ): List<Block>? {
        val coordinates = key.key.removePrefix("${prefix.key}${mark?.revision}_").removeSuffix(RETIRE_COUNTERPART)
        val fields = coordinates.split('_')
        val numbers = fields.mapNotNull(String::toIntOrNull)

        if (fields.size != COORDINATES || numbers.size != COORDINATES) {
            return null
        }

        val (x, y, z, otherX, otherZ) = numbers
        val world = chunk.world
        return when {
            y !in world.minHeight until world.maxHeight -> null
            chunkIndex(x) != chunk.x || chunkIndex(otherX) != chunk.x -> null
            chunkIndex(z) != chunk.z || chunkIndex(otherZ) != chunk.z -> null
            abs(x - otherX) + abs(z - otherZ) != 1 -> null
            else -> listOf(world.getBlockAt(x, y, z), world.getBlockAt(otherX, y, otherZ))
        }
    }

    private companion object {
        const val RETIRE_COUNTERPART = "_orphan"
        const val COORDINATES = 5
        const val RETRY_INTERVAL = 20
    }
}

private fun Block.isOrphanOf(blocks: List<Block>): Boolean {
    val structure = BedStructure.find(this) ?: return false
    return structure.counterpart in blocks && !structure.isComplete()
}
