// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import ru.h1karo.sharecontrol.core.blocks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.ClearBlockMarkResult
import java.util.UUID

/** Reads, writes and restores the encoded record at one chunk PDC key. */
internal class ChunkMarkData {
    fun read(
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

    fun write(
        container: PersistentDataContainer,
        key: NamespacedKey,
        materialKey: String,
        attribution: BlockAttribution,
        previousBytes: ByteArray?,
    ): BlockMark? {
        val mark = BlockMark(materialKey, attribution, UUID.randomUUID())
        val encoded = BlockMarkCodec.encode(mark)
        return try {
            container.set(key, PersistentDataType.BYTE_ARRAY, encoded)
            mark
        } catch (_: RuntimeException) {
            restoreAfterWriteFailure(container, key, encoded, previousBytes)
            null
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

    fun remove(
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

    sealed interface StoredRecord {
        data object Empty : StoredRecord

        data class Available(
            val mark: BlockMark,
            val encoded: ByteArray,
        ) : StoredRecord

        data object Unavailable : StoredRecord
    }
}
