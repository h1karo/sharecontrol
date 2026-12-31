// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.destroystokyo.paper.event.server.ServerTickEndEvent
import org.bukkit.Chunk
import org.bukkit.NamespacedKey
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.context.WorldId
import java.util.UUID
import java.util.logging.Level

/** Loaded intents guard all normal block consumers without pinning a damaged chunk in memory. */
internal class MovementJournal(
    private val plugin: JavaPlugin,
    private val batches: BlockMarkBatches,
) : Listener,
    PendingBlockLookup {
    private val prefix = NamespacedKey(plugin, "movement_")
    private val active = mutableMapOf<MarkChunk, MutableMap<NamespacedKey, Entry>>()
    private val unreadable = mutableSetOf<MarkChunk>()

    init {
        plugin.server.worlds.forEach { world -> world.loadedChunks.forEach(::load) }
    }

    override fun contains(position: BlockPosition): Boolean {
        val chunk = chunkPosition(position)
        return chunk in unreadable || active[chunk]?.values?.any { position in it.intent.before } == true
    }

    fun extending(
        base: BlockPosition,
        head: BlockPosition,
        baseData: String,
    ): Boolean {
        val chunk = chunkPosition(base)
        val entries = active[chunk]?.values ?: return false
        // Reloaded intents may describe partial or conflicting worlds, never a new animation.
        val push = entries.firstOrNull { it.intent.extends(base, head) }
        return chunk !in unreadable && push?.animating == true && push.intent.after[base]?.data == baseData
    }

    @Suppress("TooGenericExceptionCaught")
    fun begin(
        chunk: Chunk,
        intent: MovementIntent,
    ): Boolean {
        val position = chunk.locationKey()
        val key = NamespacedKey(plugin, "${prefix.key}${UUID.randomUUID()}")
        return try {
            val encoded = MovementCodec.encode(intent)
            val decoded = MovementCodec.decode(encoded, position, chunk.world.minHeight until chunk.world.maxHeight)
            if (decoded != intent || intent.before.keys.any(::contains)) {
                return false
            }

            val storage = chunk.persistentDataContainer
            storage.set(key, PersistentDataType.BYTE_ARRAY, encoded)
            active.getOrPut(position) { mutableMapOf() }[key] = Entry(intent, encoded, fresh = true)
            storage.get(key, PersistentDataType.BYTE_ARRAY).contentEquals(encoded)
        } catch (failure: RuntimeException) {
            unreadable += position
            plugin.logger.log(Level.WARNING, "Cannot journal block movement in $position.", failure)
            false
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun onLoad(event: ChunkLoadEvent) = load(event.chunk)

    @Suppress("TooGenericExceptionCaught")
    private fun load(chunk: Chunk) {
        val position = chunk.locationKey()
        active.remove(position)
        unreadable.remove(position)
        try {
            val storage = chunk.persistentDataContainer
            val heights = chunk.world.minHeight until chunk.world.maxHeight
            val keys = storage.keys.filter { it.namespace == prefix.namespace && it.key.startsWith(prefix.key) }
            for (key in keys) {
                val bytes = storage.get(key, PersistentDataType.BYTE_ARRAY)
                val intent = bytes?.let { MovementCodec.decode(it, position, heights) }
                if (intent == null || intent.before.keys.any(::contains)) {
                    unreadable += position
                    plugin.logger.warning("Cannot recover movement $key in $position. Check the chunk backup.")
                    return
                }

                active.getOrPut(position) { mutableMapOf() }[key] = Entry(intent, bytes, fresh = false)
            }
        } catch (failure: RuntimeException) {
            unreadable += position
            plugin.logger.log(Level.WARNING, "Cannot read movement journal in $position.", failure)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun retry(event: ServerTickEndEvent) {
        for (position in active.keys.toList()) {
            val world = plugin.server.getWorld(position.world.value)
            if (world == null || !world.isChunkLoaded(position.x, position.z)) {
                active.remove(position)
                continue
            }

            if (position !in unreadable) {
                settle(world.getChunkAt(position.x, position.z), position, event.tickNumber)
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun settle(
        chunk: Chunk,
        position: MarkChunk,
        tick: Int,
    ) {
        val entries = active.getValue(position)
        try {
            val storage = chunk.persistentDataContainer
            for ((key, entry) in entries.toMap()) {
                if (entry.attempts >= RETRY_INTERVAL && tick % RETRY_INTERVAL != 0) {
                    continue
                }

                val intent = entry.intent
                val bytes = storage.get(key, PersistentDataType.BYTE_ARRAY)
                if (!bytes.contentEquals(entry.encoded)) {
                    unreadable += position
                    plugin.logger.warning("Movement $key changed in $position. Check the chunk backup.")
                    return
                }

                val live =
                    intent.before.keys.associateWith {
                        val block = chunk.world.getBlockAt(it.x, it.y, it.z)
                        block.blockData.asString
                    }
                if (intent.settle(batches, live)) {
                    storage.remove(key)
                    entries.remove(key)
                } else {
                    entry.attempts++
                    if (entry.attempts == RETRY_INTERVAL) {
                        plugin.logger.warning("Unresolved movement $key at ${intent.before.keys}. Retrying.")
                    }
                }
            }

            if (entries.isEmpty()) {
                active.remove(position)
            }
        } catch (failure: RuntimeException) {
            unreadable += position
            plugin.logger.log(Level.WARNING, "Cannot settle movement in $position.", failure)
        }
    }

    private class Entry(
        val intent: MovementIntent,
        val encoded: ByteArray,
        val fresh: Boolean,
        var attempts: Int = 0,
    ) {
        val animating: Boolean get() = fresh && attempts < ANIMATION_TICKS
    }

    private companion object {
        const val ANIMATION_TICKS = 3
        const val RETRY_INTERVAL = 20
    }

    private fun Chunk.locationKey(): MarkChunk = MarkChunk(WorldId(world.uid), x, z)
}
