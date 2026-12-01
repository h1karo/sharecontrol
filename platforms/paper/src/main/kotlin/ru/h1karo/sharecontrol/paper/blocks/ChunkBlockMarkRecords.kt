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
                val encoded = BlockMarkCodec.encode(BlockMark(observedMaterialKey, attribution))
                writeNewRecord(container, key, encoded)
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

    fun clearBlockMark(
        container: PersistentDataContainer,
        key: NamespacedKey,
        expectedMaterialKey: String,
    ): ClearBlockMarkResult =
        when (val record = readRecord(container, key)) {
            StoredRecord.Empty -> {
                ClearBlockMarkResult.AlreadyUnmarked
            }

            StoredRecord.Unavailable -> {
                ClearBlockMarkResult.Unavailable
            }

            is StoredRecord.Available -> {
                if (record.mark.materialKey != expectedMaterialKey) {
                    ClearBlockMarkResult.MaterialMismatch
                } else {
                    removeRecord(container, key, record.encoded)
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
