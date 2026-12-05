// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import ru.h1karo.sharecontrol.core.blocks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.ClearBlockMarkResult
import ru.h1karo.sharecontrol.core.blocks.StoredMarkSetResult
import java.util.UUID

/** Conditional per-coordinate PDC record operations shared by Paper block-mark callers. */
internal class ChunkBlockMarkRecords {
    fun read(
        container: PersistentDataContainer,
        key: NamespacedKey,
        observedMaterialKey: String,
    ): BlockMarkReadResult =
        when (val record = readRecord(container, key)) {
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

    fun setBlockMark(
        container: PersistentDataContainer,
        key: NamespacedKey,
        observedMaterialKey: String,
        attribution: BlockAttribution,
    ): StoredMarkSetResult =
        when (val record = readRecord(container, key)) {
            StoredRecord.Empty -> {
                writeRecord(container, key, observedMaterialKey, attribution, previousBytes = null)
            }

            StoredRecord.Unavailable -> {
                StoredMarkSetResult.Unavailable
            }

            is StoredRecord.Available -> {
                if (record.mark.materialKey == observedMaterialKey) {
                    StoredMarkSetResult.AlreadyMarked
                } else {
                    StoredMarkSetResult.MaterialChanged
                }
            }
        }

    fun recordPlacement(
        container: PersistentDataContainer,
        key: NamespacedKey,
        observedMaterialKey: String,
        attribution: BlockAttribution,
        expectedMark: BlockMark?,
    ): StoredMarkSetResult {
        val record = readRecord(container, key)
        if (record == StoredRecord.Unavailable) {
            return StoredMarkSetResult.Unavailable
        }

        val previous = record as? StoredRecord.Available
        return if (previous?.mark == expectedMark) {
            writeRecord(container, key, observedMaterialKey, attribution, previous?.encoded)
        } else {
            StoredMarkSetResult.MaterialChanged
        }
    }

    fun clearBlockMark(
        container: PersistentDataContainer,
        key: NamespacedKey,
        expectedMaterialKey: String,
    ): ClearBlockMarkResult = clearRecord(container, key) { mark -> mark.materialKey == expectedMaterialKey }

    fun clearBlockMark(
        container: PersistentDataContainer,
        key: NamespacedKey,
        expectedMark: BlockMark,
    ): ClearBlockMarkResult = clearRecord(container, key) { mark -> mark == expectedMark }

    private fun clearRecord(
        container: PersistentDataContainer,
        key: NamespacedKey,
        matches: (BlockMark) -> Boolean,
    ): ClearBlockMarkResult =
        when (val record = readRecord(container, key)) {
            StoredRecord.Empty -> {
                ClearBlockMarkResult.AlreadyUnmarked
            }

            StoredRecord.Unavailable -> {
                ClearBlockMarkResult.Unavailable
            }

            is StoredRecord.Available -> {
                if (matches(record.mark)) {
                    removeRecord(container, key, record.encoded)
                } else {
                    ClearBlockMarkResult.MaterialMismatch
                }
            }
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

    private fun writeRecord(
        container: PersistentDataContainer,
        key: NamespacedKey,
        materialKey: String,
        attribution: BlockAttribution,
        previousBytes: ByteArray?,
    ): StoredMarkSetResult {
        val encoded = BlockMarkCodec.encode(BlockMark(materialKey, attribution, UUID.randomUUID()))
        return try {
            container.set(key, PersistentDataType.BYTE_ARRAY, encoded)
            StoredMarkSetResult.Marked
        } catch (_: RuntimeException) {
            restoreAfterWriteFailure(container, key, encoded, previousBytes)
            StoredMarkSetResult.Unavailable
        }
    }

    private fun restoreAfterWriteFailure(
        container: PersistentDataContainer,
        key: NamespacedKey,
        attemptedBytes: ByteArray,
        previousBytes: ByteArray?,
    ) {
        try {
            val current = container.get(key, PersistentDataType.BYTE_ARRAY)
            if (current?.contentEquals(attemptedBytes) == true) {
                if (previousBytes == null) {
                    container.remove(key)
                } else {
                    container.set(key, PersistentDataType.BYTE_ARRAY, previousBytes)
                }
            }
        } catch (_: RuntimeException) {
            // Report the record as unavailable and retain any bytes the container kept.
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
            // Keep the record unavailable when the restore cannot be confirmed.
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
}
