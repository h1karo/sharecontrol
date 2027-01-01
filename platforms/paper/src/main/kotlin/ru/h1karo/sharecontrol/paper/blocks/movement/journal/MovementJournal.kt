// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.movement.journal

import com.destroystokyo.paper.event.server.ServerTickEndEvent
import com.google.inject.Inject
import org.bukkit.Chunk
import org.bukkit.NamespacedKey
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatchWriteException
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockLookup
import ru.h1karo.sharecontrol.paper.blocks.diagnostics.MarkStorageDiagnostics
import ru.h1karo.sharecontrol.paper.blocks.position.ChunkPosition
import ru.h1karo.sharecontrol.paper.blocks.position.chunkPosition
import ru.h1karo.sharecontrol.paper.blocks.position.isLoaded
import java.io.IOException
import java.util.UUID

/** Loaded intents guard all normal block consumers without pinning a damaged chunk in memory. */
internal class MovementJournal
    @Inject
    constructor(
        private val plugin: JavaPlugin,
        batches: BlockMarkBatches,
    ) : Listener,
        PendingBlockLookup {
        private val settlement = SettleBlockMovement(batches)
        private lateinit var prefix: NamespacedKey
        private val failures = MarkStorageDiagnostics()
        private val active = mutableMapOf<ChunkPosition, MutableMap<NamespacedKey, Entry>>()
        private val unreadable = mutableSetOf<ChunkPosition>()
        private val settling = mutableSetOf<ChunkPosition>()

        /** Scan only during ATTACH, after command assembly and before registering any block listener. */
        fun start() {
            prefix = NamespacedKey(plugin, "movement_")
            plugin.server.worlds.forEach { world -> world.loadedChunks.forEach(::load) }
        }

        /** Unresolved intents remain in chunk storage for the next attachment. */
        fun stop() {
            active.clear()
            unreadable.clear()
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
            val push = entries.firstOrNull { it.intent.extends(base = base, head = head) }
            return chunk !in unreadable && push?.animating == true && push.intent.after[base]?.data == baseData
        }

        sealed class BeginFailure(
            message: String,
            cause: Throwable? = null,
        ) : RuntimeException(message, cause) {
            class Conflict : BeginFailure("Movement overlaps another reservation.")

            class InvalidIntent : BeginFailure("Movement cannot be recovered in this chunk.")

            class Unconfirmed : BeginFailure("Stored movement differs from the intended bytes.")

            class Storage(
                cause: Throwable,
            ) : BeginFailure("Cannot store movement.", cause)
        }

        /**
         * On return the chunk PDC has confirmed the exact bytes and the positions are reserved.
         * This does not flush the chunk to disk.
         * @throws BeginFailure.Conflict if a position is already reserved.
         * @throws BeginFailure.InvalidIntent if the snapshots cannot be recovered here.
         * @throws BeginFailure.Unconfirmed if readback differs. The active entry remains for revalidation.
         * @throws BeginFailure.Storage on a storage failure. The chunk stays guarded until reload.
         */
        @Suppress("TooGenericExceptionCaught")
        @Throws(
            BeginFailure.Conflict::class,
            BeginFailure.InvalidIntent::class,
            BeginFailure.Unconfirmed::class,
            BeginFailure.Storage::class,
        )
        fun begin(
            chunk: Chunk,
            intent: MovementIntent,
        ) {
            val position = chunk.chunkPosition()
            val key = NamespacedKey(plugin, "${prefix.key}${UUID.randomUUID()}")
            val failure =
                try {
                    val encoded = MovementCodec.encode(intent)
                    val heights = chunk.world.minHeight until chunk.world.maxHeight
                    val decoded = MovementCodec.decode(encoded, position, heights)
                    when {
                        decoded != intent -> {
                            BeginFailure.InvalidIntent()
                        }

                        intent.before.keys.any(::contains) -> {
                            BeginFailure.Conflict()
                        }

                        else -> {
                            val storage = chunk.persistentDataContainer
                            storage.set(key, PersistentDataType.BYTE_ARRAY, encoded)
                            val entries = active.getOrPut(position) { mutableMapOf() }
                            entries[key] = Entry(intent, encoded, mayAnimate = true)
                            val stored = storage.get(key, PersistentDataType.BYTE_ARRAY)
                            if (stored.contentEquals(encoded)) null else BeginFailure.Unconfirmed()
                        }
                    }
                } catch (cause: RuntimeException) {
                    quarantineAndReport(position, cause)
                } catch (cause: IOException) {
                    quarantineAndReport(position, cause)
                }

            if (failure != null) {
                throw failure
            }
        }

        private fun quarantineAndReport(
            position: ChunkPosition,
            failure: Exception,
        ): BeginFailure.Storage {
            unreadable += position
            failures.report(plugin.logger, "journal block movement in $position", failure)
            return BeginFailure.Storage(failure)
        }

        @EventHandler(priority = EventPriority.LOWEST)
        fun onLoad(event: ChunkLoadEvent) = load(event.chunk)

        @Suppress("TooGenericExceptionCaught")
        private fun load(chunk: Chunk) {
            val position = chunk.chunkPosition()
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
                        val warning = "Cannot recover movement $key in $position. Check the chunk backup."
                        failures.warnQuarantine(plugin.logger, warning)
                        return
                    }

                    active.getOrPut(position) { mutableMapOf() }[key] = Entry(intent, bytes, mayAnimate = false)
                }
            } catch (failure: RuntimeException) {
                unreadable += position
                failures.report(plugin.logger, "read movement journal in $position", failure)
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        fun retry(event: ServerTickEndEvent) {
            for (position in active.keys.toList()) {
                val world = plugin.server.getWorld(position.world.value)
                if (world == null || !world.isLoaded(position)) {
                    active.remove(position)
                    continue
                }

                if (position !in unreadable) {
                    settleLoaded(world.getChunkAt(position.x, position.z), event.tickNumber)
                }
            }
        }

        /** Settle due intents in one currently loaded chunk on the server thread. Only reload lifts quarantine. */
        @Suppress("TooGenericExceptionCaught")
        fun settleLoaded(
            chunk: Chunk,
            tick: Int,
        ) {
            check(plugin.server.isPrimaryThread) { "Movement settlement requires the server thread." }
            val position = chunk.chunkPosition()
            val entries = active[position]
            val loaded = plugin.server.getWorld(position.world.value) === chunk.world && chunk.isLoaded
            if (!loaded || entries == null || position in unreadable) {
                return
            }

            // Logging can synchronously re-enter through another wrapper for the same chunk.
            val acquired = settling.add(position)
            if (!acquired) {
                return
            }

            try {
                settleDue(chunk, position, entries, tick)
            } catch (failure: RuntimeException) {
                if (active[position] === entries) {
                    unreadable += position
                }

                failures.report(plugin.logger, "settle movement in $position", failure)
            } finally {
                settling.remove(position)
            }
        }

        private fun settleDue(
            chunk: Chunk,
            position: ChunkPosition,
            entries: MutableMap<NamespacedKey, Entry>,
            tick: Int,
        ) {
            val storage = chunk.persistentDataContainer
            for ((key, entry) in entries.toMap()) {
                if (active[position] !== entries || position in unreadable) {
                    return
                }

                if (!entry.due(tick)) {
                    continue
                }

                // Stop or a fresh load can revoke this pass during a diagnostic callback.
                val outcome = entry.settle(chunk, storage, key)
                if (active[position] !== entries) {
                    return
                }

                when (outcome) {
                    Outcome.RETIRED -> {
                        entries.remove(key)
                    }

                    Outcome.RETRY -> {
                        entry.recordRetry {
                            val warning = "Unresolved movement $key at ${entry.intent.before.keys}. Retrying."
                            failures.warnRetry(plugin.logger, warning)
                        }
                    }

                    Outcome.CHANGED -> {
                        unreadable += position
                        val warning = "Movement $key changed in $position. Check the chunk backup."
                        failures.warnQuarantine(plugin.logger, warning)
                    }
                }
            }

            if (entries.isEmpty() && active[position] === entries) {
                active.remove(position)
            }
        }

        private enum class Outcome {
            RETIRED,
            RETRY,
            CHANGED,
        }

        private inner class Entry(
            val intent: MovementIntent,
            private val encoded: ByteArray,
            private var mayAnimate: Boolean,
            private var attempts: Int = 0,
        ) {
            fun settle(
                chunk: Chunk,
                storage: PersistentDataContainer,
                key: NamespacedKey,
            ): Outcome {
                val bytes = storage.get(key, PersistentDataType.BYTE_ARRAY)
                if (!bytes.contentEquals(encoded)) {
                    return Outcome.CHANGED
                }

                val live =
                    intent.before.keys.associateWith {
                        val block = chunk.world.getBlockAt(it.x, it.y, it.z)
                        block.blockData.asString
                    }
                return try {
                    when (settlement.reconcile(intent, live)) {
                        SettleBlockMovement.Outcome.SETTLED -> retire(storage, key)
                        SettleBlockMovement.Outcome.PENDING -> Outcome.RETRY
                    }
                } catch (failure: BlockMarkBatchWriteException) {
                    failures.report(plugin.logger, "transfer marks for $key", failure)
                    Outcome.RETRY
                } catch (_: SettleBlockMovement.WriteRejected) {
                    Outcome.RETRY
                }
            }

            /** A provider may fail before or after mutation. Confirm absence regardless of the stored type. */
            @Suppress("TooGenericExceptionCaught")
            private fun retire(
                storage: PersistentDataContainer,
                key: NamespacedKey,
            ): Outcome {
                // A settled push cannot authorize a short pulse while its journal is waiting for removal.
                mayAnimate = false
                val current = storage.get(key, PersistentDataType.BYTE_ARRAY)
                if (!current.contentEquals(encoded)) {
                    return Outcome.CHANGED
                }

                try {
                    storage.remove(key)
                } catch (failure: RuntimeException) {
                    failures.report(plugin.logger, "retire movement $key", failure)
                }

                return if (storage.has(key)) {
                    val retained = storage.get(key, PersistentDataType.BYTE_ARRAY)
                    if (retained.contentEquals(encoded)) Outcome.RETRY else Outcome.CHANGED
                } else {
                    Outcome.RETIRED
                }
            }

            fun recordRetry(warn: () -> Unit) {
                attempts++
                if (attempts == RETRY_INTERVAL) {
                    warn()
                }
            }

            fun due(tick: Int): Boolean = attempts < RETRY_INTERVAL || tick % RETRY_INTERVAL == 0

            val animating: Boolean get() = mayAnimate && attempts < ANIMATION_TICKS
        }

        private companion object {
            const val ANIMATION_TICKS = 3
            const val RETRY_INTERVAL = 20
        }
    }
