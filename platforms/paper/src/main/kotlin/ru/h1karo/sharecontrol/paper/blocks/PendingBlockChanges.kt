// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.google.inject.Inject
import com.google.inject.Provider
import com.google.inject.Singleton
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.context.WorldId
import java.util.logging.Level

/**
 * Paper placement and breaking finish after event dispatch. Hold affected positions against
 * another guarded operation, and keep their chunks loaded until the completed outcome is known.
 */
@Singleton
internal class PendingBlockChanges
    @Inject
    constructor(
        pluginProvider: Provider<JavaPlugin>,
    ) : AutoCloseable,
        PendingBlockLookup {
        private val plugin: JavaPlugin by lazy(pluginProvider::get)
        private val pending = mutableMapOf<BlockPosition, Change>()
        private val ownedTickets = mutableSetOf<ChunkPosition>()

        fun contains(block: Block): Boolean = contains(block.position())

        override fun contains(position: BlockPosition): Boolean = position in pending

        @Suppress("TooGenericExceptionCaught")
        fun add(
            block: Block,
            finish: () -> Boolean,
        ): Boolean {
            val position = block.position()
            val chunk = ChunkPosition(block.world, block.x shr CHUNK_SHIFT, block.z shr CHUNK_SHIFT)
            if (pending.putIfAbsent(position, Change(chunk, finish)) != null) {
                return false
            }

            return try {
                if (chunk !in ownedTickets && chunk.world.addPluginChunkTicket(chunk.x, chunk.z, plugin)) {
                    ownedTickets += chunk
                }

                true
            } catch (failure: RuntimeException) {
                pending.remove(position)
                val message = "Cannot keep the chunk at $position loaded for a block change."
                plugin.logger.log(Level.WARNING, message, failure)
                false
            }
        }

        fun settle() {
            if (pending.isEmpty()) {
                return
            }

            for ((position, change) in pending.toMap()) {
                if (change.finish()) {
                    pending.remove(position)
                }
            }

            val occupied = pending.values.mapTo(mutableSetOf(), Change::chunk)
            val released = ownedTickets - occupied
            for (chunk in released) {
                chunk.world.removePluginChunkTicket(chunk.x, chunk.z, plugin)
            }

            ownedTickets.removeAll(released)
        }

        override fun close() {
            try {
                settle()
            } finally {
                for (chunk in ownedTickets) {
                    chunk.world.removePluginChunkTicket(chunk.x, chunk.z, plugin)
                }

                ownedTickets.clear()
                pending.clear()
            }
        }

        private data class ChunkPosition(
            val world: World,
            val x: Int,
            val z: Int,
        )

        private data class Change(
            val chunk: ChunkPosition,
            val finish: () -> Boolean,
        )

        private companion object {
            const val CHUNK_SHIFT = 4
        }
    }

/** Read-only view of the same block changes guarded by listeners and the chunk-backed store. */
internal fun interface PendingBlockLookup {
    fun contains(position: BlockPosition): Boolean
}

internal fun Block.position(): BlockPosition = BlockPosition(WorldId(world.uid), x, y, z)
