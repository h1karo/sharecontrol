// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.marks.chunk

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkUnavailableException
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

    @Suppress("TooGenericExceptionCaught")
    fun write(
        container: PersistentDataContainer,
        key: NamespacedKey,
        materialKey: String,
        attribution: BlockAttribution,
        previousBytes: ByteArray?,
    ): BlockMark {
        val mark = BlockMark(materialKey, attribution, UUID.randomUUID())
        val encoded = BlockMarkCodec.encode(mark)
        return try {
            container.set(key, PersistentDataType.BYTE_ARRAY, encoded)
            mark
        } catch (failure: RuntimeException) {
            recover(failure) {
                val current = container.get(key, PersistentDataType.BYTE_ARRAY)
                if (current?.contentEquals(encoded) == true) {
                    if (previousBytes == null) {
                        container.remove(key)
                    } else {
                        container.set(key, PersistentDataType.BYTE_ARRAY, previousBytes)
                    }
                }
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    fun remove(
        container: PersistentDataContainer,
        key: NamespacedKey,
        encoded: ByteArray,
    ) {
        try {
            container.remove(key)
        } catch (failure: RuntimeException) {
            recover(failure) {
                if (!container.has(key)) {
                    container.set(key, PersistentDataType.BYTE_ARRAY, encoded)
                }
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun recover(
        failure: RuntimeException,
        restore: () -> Unit,
    ): Nothing {
        try {
            restore()
        } catch (recovery: RuntimeException) {
            if (failure !== recovery) {
                failure.addSuppressed(recovery)
            }
        }

        throw BlockMarkUnavailableException(failure)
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
