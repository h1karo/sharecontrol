// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.google.inject.Inject
import org.bukkit.NamespacedKey
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.blocks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.BlockPosition
import ru.h1karo.sharecontrol.core.blocks.ClearBlockMarkResult
import ru.h1karo.sharecontrol.core.blocks.StoredMarkSetResult

/** Stores one versioned PDC record per block coordinate in its owning chunk. */
internal class PaperBlockMarks
    @Inject
    constructor(
        plugin: JavaPlugin,
        private val server: Server,
    ) : BlockMarks {
        private val keyFactory = BlockMarkKeyFactory(plugin)

        override fun read(
            position: BlockPosition,
            observedMaterialKey: String,
        ): BlockMarkReadResult =
            try {
                val container = container(position) ?: return BlockMarkReadResult.Unavailable
                val key = keyFactory.forPosition(position)
                val record = readRecord(container, key)

                when (record) {
                    StoredRecord.Empty -> {
                        BlockMarkReadResult.Unmarked
                    }

                    StoredRecord.Unavailable -> {
                        BlockMarkReadResult.Unavailable
                    }

                    is StoredRecord.Available -> {
                        if (record.mark.materialKey == observedMaterialKey) {
                            BlockMarkReadResult.Marked(record.mark)
                        } else {
                            BlockMarkReadResult.MaterialMismatch(record.mark)
                        }
                    }
                }
            } catch (_: RuntimeException) {
                BlockMarkReadResult.Unavailable
            }

        override fun setBlockMark(
            position: BlockPosition,
            observedMaterialKey: String,
            attribution: BlockAttribution,
        ): StoredMarkSetResult =
            try {
                val world = server.getWorld(position.world.value) ?: return StoredMarkSetResult.Unavailable
                val chunkX = Math.floorDiv(position.x, CHUNK_WIDTH)
                val chunkZ = Math.floorDiv(position.z, CHUNK_WIDTH)
                if (!world.isChunkLoaded(chunkX, chunkZ)) {
                    return StoredMarkSetResult.Unavailable
                }

                if (world
                        .getBlockAt(position.x, position.y, position.z)
                        .type.key.key != observedMaterialKey
                ) {
                    return StoredMarkSetResult.MaterialChanged
                }

                val container = container(position) ?: return StoredMarkSetResult.Unavailable
                val key = keyFactory.forPosition(position)
                val record = readRecord(container, key)
                val existingMark =
                    when (record) {
                        StoredRecord.Empty -> null
                        is StoredRecord.Available -> record.mark
                        StoredRecord.Unavailable -> return StoredMarkSetResult.Unavailable
                    }

                if (existingMark != null) {
                    return if (existingMark.materialKey == observedMaterialKey) {
                        StoredMarkSetResult.AlreadyMarked
                    } else {
                        StoredMarkSetResult.MaterialChanged
                    }
                }

                val encoded = BlockMarkCodec.encode(BlockMark(observedMaterialKey, attribution))
                writeNewRecord(container, key, encoded)
            } catch (_: RuntimeException) {
                StoredMarkSetResult.Unavailable
            }

        override fun clearBlockMark(
            position: BlockPosition,
            expectedMaterialKey: String,
        ): ClearBlockMarkResult =
            try {
                val container = container(position) ?: return ClearBlockMarkResult.Unavailable
                val key = keyFactory.forPosition(position)
                val record = readRecord(container, key)

                when (record) {
                    StoredRecord.Empty -> {
                        ClearBlockMarkResult.AlreadyUnmarked
                    }

                    StoredRecord.Unavailable -> {
                        ClearBlockMarkResult.Unavailable
                    }

                    is StoredRecord.Available -> {
                        if (record.mark.materialKey != expectedMaterialKey) {
                            return ClearBlockMarkResult.MaterialMismatch
                        }

                        removeRecord(container, key, record.encoded)
                    }
                }
            } catch (_: RuntimeException) {
                ClearBlockMarkResult.Unavailable
            }

        private fun container(position: BlockPosition): PersistentDataContainer? {
            val world: World = server.getWorld(position.world.value) ?: return null
            val chunkX = Math.floorDiv(position.x, CHUNK_WIDTH)
            val chunkZ = Math.floorDiv(position.z, CHUNK_WIDTH)
            return world
                .takeIf { it.isChunkLoaded(chunkX, chunkZ) }
                ?.getChunkAt(chunkX, chunkZ)
                ?.persistentDataContainer
        }

        private fun readRecord(
            container: PersistentDataContainer,
            key: NamespacedKey,
        ): StoredRecord =
            when {
                !container.has(key) -> {
                    StoredRecord.Empty
                }

                !container.has(key, PersistentDataType.BYTE_ARRAY) -> {
                    StoredRecord.Unavailable
                }

                else -> {
                    val encoded = container.get(key, PersistentDataType.BYTE_ARRAY)
                    when (val decoded = encoded?.let(BlockMarkCodec::decode)) {
                        is BlockMarkCodec.DecodeResult.Decoded -> StoredRecord.Available(decoded.mark, encoded)

                        BlockMarkCodec.DecodeResult.Malformed,
                        BlockMarkCodec.DecodeResult.UnsupportedVersion,
                        null,
                        -> StoredRecord.Unavailable
                    }
                }
            }

        private fun writeNewRecord(
            container: PersistentDataContainer,
            key: NamespacedKey,
            encoded: ByteArray,
        ): StoredMarkSetResult =
            try {
                container.set(key, PersistentDataType.BYTE_ARRAY, encoded)
                StoredMarkSetResult.Marked
            } catch (_: RuntimeException) {
                removeIfWritten(container, key, encoded)
                StoredMarkSetResult.Unavailable
            }

        private fun removeIfWritten(
            container: PersistentDataContainer,
            key: NamespacedKey,
            attemptedBytes: ByteArray,
        ) {
            try {
                val current = container.get(key, PersistentDataType.BYTE_ARRAY)
                if (current?.contentEquals(attemptedBytes) == true) {
                    container.remove(key)
                }
            } catch (_: RuntimeException) {
                // The record is already reported unavailable. Retain any bytes the container kept.
            }
        }

        private fun removeRecord(
            container: PersistentDataContainer,
            key: NamespacedKey,
            encoded: ByteArray,
        ): ClearBlockMarkResult =
            try {
                container.remove(key)
                ClearBlockMarkResult.Cleared
            } catch (_: RuntimeException) {
                restoreRecord(container, key, encoded)
                ClearBlockMarkResult.Unavailable
            }

        private fun restoreRecord(
            container: PersistentDataContainer,
            key: NamespacedKey,
            encoded: ByteArray,
        ) {
            try {
                if (!container.has(key)) {
                    container.set(key, PersistentDataType.BYTE_ARRAY, encoded)
                }
            } catch (_: RuntimeException) {
                // Keep the operation unavailable. Callers must fail closed on the block result.
            }
        }

        private sealed interface StoredRecord {
            data object Empty : StoredRecord

            data class Available(
                val mark: BlockMark,
                val encoded: ByteArray,
            ) : StoredRecord

            data object Unavailable : StoredRecord
        }

        private companion object {
            const val CHUNK_WIDTH = 16
        }
    }

private class BlockMarkKeyFactory(
    private val plugin: JavaPlugin,
) {
    fun forPosition(position: BlockPosition): NamespacedKey =
        NamespacedKey(
            plugin,
            "block_mark_${position.x}_${position.y}_${position.z}",
        )
}
