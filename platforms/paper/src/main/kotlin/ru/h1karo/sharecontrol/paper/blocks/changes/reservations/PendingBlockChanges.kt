// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.changes.reservations

import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.plugin.Plugin
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition
import ru.h1karo.sharecontrol.paper.blocks.diagnostics.MarkStorageDiagnostics
import ru.h1karo.sharecontrol.paper.blocks.position.chunkIndex
import ru.h1karo.sharecontrol.paper.blocks.position.position
import ru.h1karo.sharecontrol.paper.lifecycle.Cleanup

/**
 * Paper placement and breaking finish after event dispatch. Hold affected positions against
 * another guarded operation, and keep their chunks loaded until the completed outcome is known.
 */
internal class PendingBlockChanges(
    private val plugin: Plugin,
    private val movements: PendingBlockLookup,
) : AutoCloseable,
    PendingBlockLookup {
    private val pending = mutableMapOf<BlockPosition, Change>()
    private val restorations = mutableListOf<() -> Unit>()
    private val ticketFailures = MarkStorageDiagnostics()
    private val ownedTickets = mutableSetOf<ChunkTicketTarget>()

    fun contains(block: Block): Boolean = contains(block.position())

    override fun contains(position: BlockPosition): Boolean = position in pending || movements.contains(position)

    /**
     * Reserve all positions until [finish] returns true. A false result keeps the reservation for another tick.
     * @throws ReservationException.Conflict for an empty, duplicate or occupied selection.
     * @throws ReservationException.TicketFailure if acquiring tickets fails. Cleanup failures are suppressed on it.
     */
    @Throws(ReservationException.Conflict::class, ReservationException.TicketFailure::class)
    @Suppress("TooGenericExceptionCaught")
    fun reserve(
        blocks: List<Block>,
        finish: () -> Boolean,
    ) {
        val change = prepare(blocks, finish)
        val (positions, chunks) = change
        positions.forEach { pending[it] = change }
        val acquired = mutableListOf<ChunkTicketTarget>()
        var inspectionFailure: RuntimeException? = null
        try {
            for (chunk in chunks) {
                if (chunk in ownedTickets) {
                    continue
                }

                chunk.acquire(plugin, { inspectionFailure = it }) {
                    ownedTickets += chunk
                    acquired += chunk
                }
            }
        } catch (failure: RuntimeException) {
            positions.forEach(pending::remove)
            val operation = "keep the chunks loaded for a block change at $positions"
            val rejected = ReservationException.TicketFailure(operation, failure)
            inspectionFailure?.let(rejected::addSuppressed)
            releaseUnused(acquired) { _, recovery -> rejected.addSuppressed(recovery) }
            throw rejected
        }
    }

    /** Apply the caller's veto or restoration policy only to reservation failures. */
    fun <T> handleReservationFailure(
        onFailure: () -> T,
        action: () -> T,
    ): T =
        try {
            action()
        } catch (_: ReservationException.Conflict) {
            onFailure()
        } catch (failure: ReservationException.TicketFailure) {
            ticketFailures.report(plugin.logger, failure.operation, failure)
            onFailure()
        }

    private fun prepare(
        blocks: List<Block>,
        finish: () -> Boolean,
    ): Change {
        val positions = blocks.map(Block::position)
        val chunks = blocks.map(ChunkTicketTarget::from).distinct()
        val invalid = chunks.isEmpty() || positions.toSet().size != positions.size
        if (invalid || positions.any(::contains)) {
            throw ReservationException.Conflict()
        }

        return Change(positions, chunks, finish)
    }

    /** Roll back Paper's provisional actuator even when a failed journal already guards the position. */
    fun restoreAfterDispatch(
        blocks: List<Block>,
        restore: () -> Unit,
    ) {
        handleReservationFailure(onFailure = { restorations += restore }) {
            reserve(blocks) {
                restore()
                true
            }
        }
    }

    fun settle() {
        finishPending()
        if (ownedTickets.isNotEmpty()) {
            releaseUnused(ownedTickets.toList()) { chunk, failure ->
                val operation = "release a block change ticket at (${chunk.x}, ${chunk.z}) in ${chunk.world.uid}"
                ticketFailures.report(plugin.logger, operation, failure)
            }
        }
    }

    private fun finishPending() {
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
    }

    @Suppress("TooGenericExceptionCaught")
    private fun releaseUnused(
        candidates: List<ChunkTicketTarget>,
        onFailure: (ChunkTicketTarget, RuntimeException) -> Unit,
    ) {
        val occupied = pending.values.flatMapTo(mutableSetOf(), Change::chunks)
        for (chunk in candidates) {
            if (chunk in occupied) {
                continue
            }

            try {
                release(chunk)
            } catch (failure: RuntimeException) {
                onFailure(chunk, failure)
            }
        }
    }

    private fun release(chunk: ChunkTicketTarget) {
        chunk.world.removePluginChunkTicket(chunk.x, chunk.z, plugin)
        ownedTickets.remove(chunk)
    }

    override fun close() {
        val cleanup = Cleanup()
        cleanup.attempt(::finishPending)
        for (chunk in ownedTickets.toList()) {
            cleanup.attempt { release(chunk) }
        }

        restorations.clear()
        pending.clear()
        cleanup.finish()
    }

    private data class ChunkTicketTarget(
        val world: World,
        val x: Int,
        val z: Int,
    ) {
        @Suppress("TooGenericExceptionCaught")
        fun acquire(
            plugin: Plugin,
            onInspectionFailure: (RuntimeException) -> Unit,
            onAcquired: () -> Unit,
        ) {
            if (plugin in world.getPluginChunkTickets(x, z)) {
                return
            }

            val added =
                try {
                    world.addPluginChunkTicket(x, z, plugin)
                } catch (failure: RuntimeException) {
                    // Paper installs the ticket before loading the chunk. A failed load can leave it installed.
                    recordAcquisitionAfterFailure(plugin, onInspectionFailure, onAcquired)
                    throw failure
                }

            if (added) {
                onAcquired()
            }
        }

        @Suppress("TooGenericExceptionCaught")
        private fun recordAcquisitionAfterFailure(
            plugin: Plugin,
            onInspectionFailure: (RuntimeException) -> Unit,
            onAcquired: () -> Unit,
        ) {
            val installed =
                try {
                    plugin in world.getPluginChunkTickets(x, z)
                } catch (inspection: RuntimeException) {
                    onInspectionFailure(inspection)

                    // No ticket belonged to this plugin immediately before the synchronous acquisition.
                    true
                }

            if (installed) {
                onAcquired()
            }
        }

        companion object {
            fun from(block: Block): ChunkTicketTarget {
                val chunkX = chunkIndex(block.x)
                val chunkZ = chunkIndex(block.z)
                return ChunkTicketTarget(block.world, chunkX, chunkZ)
            }
        }
    }

    private data class Change(
        val positions: List<BlockPosition>,
        val chunks: List<ChunkTicketTarget>,
        val finish: () -> Boolean,
    )
}
