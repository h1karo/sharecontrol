// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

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
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches.BlockMarkBatchWriteResult
import ru.h1karo.sharecontrol.core.context.WorldId
import kotlin.math.abs

/** Keep the dismantled revision with its chunk without holding a ticket while records are unreadable. */
internal class BedMarkCleanup(
    pluginProvider: () -> JavaPlugin,
    private val batches: BlockMarkBatches,
    private val pending: PendingBlockLookup,
) : Listener {
    private val plugin by lazy(pluginProvider)
    private val records = ChunkMarkData()
    private val prefix by lazy { NamespacedKey(plugin, "bed_cleanup_") }
    private val active = mutableSetOf<MarkChunk>()

    fun trackLoaded() {
        plugin.server.worlds.forEach { world -> world.loadedChunks.forEach(::track) }
    }

    private fun snapshot(blocks: List<Block>): BlockMarkBatchSnapshot? {
        val read = batches.readBatch(blocks.map(Block::position))
        return (read as? BlockMarkBatchReadResult.Available)?.snapshot
    }

    fun clear(
        blocks: List<Block>,
        mark: BlockMark,
        retireCounterpart: Boolean,
    ): Boolean {
        val current = snapshot(blocks) ?: return false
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
        return when (batches.writeBatch(current, changes)) {
            BlockMarkBatchWriteResult.Applied, BlockMarkBatchWriteResult.Unchanged -> true
            is BlockMarkBatchWriteResult.Rejected -> false
        }
    }

    fun defer(
        blocks: List<Block>,
        mark: BlockMark,
        retireCounterpart: Boolean,
    ): Boolean {
        val (first, second) = blocks
        val action = if (retireCounterpart) RETIRE_COUNTERPART else ""
        val suffix = "${first.x}_${first.y}_${first.z}_${second.x}_${second.z}$action"
        val key = NamespacedKey(plugin, "${prefix.key}${mark.revision}_$suffix")
        val storage = first.chunk.persistentDataContainer
        if (storage.has(key)) {
            return false
        }

        storage.set(key, PersistentDataType.BYTE_ARRAY, BlockMarkCodec.encode(mark))
        active += chunkPosition(first.position())
        plugin.logger.warning("Deferred cleanup of bed revision ${mark.revision} at ${first.position()}.")
        return true
    }

    @EventHandler
    fun onLoad(event: ChunkLoadEvent) = track(event.chunk)

    private fun track(chunk: Chunk) {
        if (keys(chunk).isNotEmpty()) {
            active += MarkChunk(WorldId(chunk.world.uid), chunk.x, chunk.z)
        }
    }

    private fun keys(chunk: Chunk): List<NamespacedKey> =
        chunk.persistentDataContainer.keys.filter { it.namespace == prefix.namespace && it.key.startsWith(prefix.key) }

    @EventHandler
    fun retry(event: ServerTickEndEvent) {
        if (event.tickNumber % RETRY_INTERVAL == 0) {
            active.removeAll { position ->
                val world = plugin.server.getWorld(position.world.value)
                world == null || !world.isChunkLoaded(position.x, position.z) ||
                    retryLoaded(world.getChunkAt(position.x, position.z))
            }
        }
    }

    private fun retryLoaded(chunk: Chunk): Boolean {
        val storage = chunk.persistentDataContainer
        var complete = true
        for (key in keys(chunk)) {
            val record = records.read(storage, key) as? ChunkMarkData.StoredRecord.Available
            val mark = record?.mark
            val blocks = parts(chunk, key, mark)
            if (blocks == null || mark?.revision == null || mark.materialKey != Material.WHITE_BED.key.key) {
                complete = false
                continue
            }

            val retireCounterpart = key.key.endsWith(RETIRE_COUNTERPART)
            if (blocks.none { pending.contains(it.position()) } && clear(blocks, mark, retireCounterpart)) {
                storage.remove(key)
            } else {
                complete = false
            }
        }
        return complete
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
            x shr SHIFT != chunk.x || otherX shr SHIFT != chunk.x -> null
            z shr SHIFT != chunk.z || otherZ shr SHIFT != chunk.z -> null
            abs(x - otherX) + abs(z - otherZ) != 1 -> null
            else -> listOf(world.getBlockAt(x, y, z), world.getBlockAt(otherX, y, otherZ))
        }
    }

    private companion object {
        const val RETIRE_COUNTERPART = "_orphan"
        const val SHIFT = 4
        const val COORDINATES = 5
        const val RETRY_INTERVAL = 20
    }
}

private fun Block.isOrphanOf(blocks: List<Block>): Boolean {
    val structure = BedStructure.discover(this) ?: return false
    return structure.counterpart in blocks && !structure.isComplete()
}
