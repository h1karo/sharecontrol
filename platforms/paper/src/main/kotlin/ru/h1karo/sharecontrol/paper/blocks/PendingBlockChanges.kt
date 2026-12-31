// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.google.inject.Inject
import com.google.inject.Provider
import com.google.inject.Singleton
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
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
        var movements: PendingBlockLookup = PendingBlockLookup { false }
        private val pending = mutableMapOf<BlockPosition, Change>()
        private val restorations = mutableListOf<() -> Unit>()
        private val ownedTickets = mutableSetOf<ChunkPosition>()

        fun contains(block: Block): Boolean = contains(block.position())

        override fun contains(position: BlockPosition): Boolean = position in pending || movements.contains(position)

        fun add(
            block: Block,
            finish: () -> Boolean,
        ): Boolean = add(listOf(block), finish)

        @Suppress("TooGenericExceptionCaught")
        fun add(
            blocks: List<Block>,
            finish: () -> Boolean,
        ): Boolean {
            val change = prepare(blocks, finish) ?: return false
            val (positions, chunks) = change
            positions.forEach { pending[it] = change }
            return try {
                for (chunk in chunks) {
                    if (chunk !in ownedTickets && chunk.world.addPluginChunkTicket(chunk.x, chunk.z, plugin)) {
                        ownedTickets += chunk
                    }
                }

                true
            } catch (failure: RuntimeException) {
                positions.forEach(pending::remove)
                val message = "Cannot keep the chunks loaded for a block change at $positions."
                plugin.logger.log(Level.WARNING, message, failure)
                false
            }
        }

        private fun prepare(
            blocks: List<Block>,
            finish: () -> Boolean,
        ): Change? {
            val positions = blocks.map(Block::position)
            val chunks = blocks.map(::chunkPosition).distinct()
            val invalid = chunks.isEmpty() || positions.toSet().size != positions.size
            return if (invalid || positions.any(::contains)) {
                null
            } else {
                Change(positions, chunks, finish)
            }
        }

        /** Roll back Paper's provisional actuator even when a failed journal already guards the position. */
        fun restoreAfterDispatch(
            blocks: List<Block>,
            restore: () -> Unit,
        ) {
            val reserved =
                add(blocks) {
                    restore()
                    true
                }
            if (!reserved) {
                restorations += restore
            }
        }

        fun settle() {
            val queued = restorations.toList()
            restorations.clear()
            queued.forEach { it() }

            if (pending.isEmpty()) {
                return
            }

            for (change in pending.values.toSet()) {
                if (change.finish()) {
                    change.positions.forEach(pending::remove)
                }
            }

            val occupied = pending.values.flatMapTo(mutableSetOf(), Change::chunks)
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

                restorations.clear()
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
            val positions: List<BlockPosition>,
            val chunks: List<ChunkPosition>,
            val finish: () -> Boolean,
        )

        private fun chunkPosition(block: Block): ChunkPosition {
            val chunkX = block.x shr CHUNK_SHIFT
            val chunkZ = block.z shr CHUNK_SHIFT
            return ChunkPosition(block.world, chunkX, chunkZ)
        }

        private companion object {
            const val CHUNK_SHIFT = 4
        }
    }

/** Read-only view of the same block changes guarded by listeners and the chunk-backed store. */
internal fun interface PendingBlockLookup {
    fun contains(position: BlockPosition): Boolean
}

internal fun Block.position(): BlockPosition = BlockPosition(WorldId(world.uid), x, y, z)
