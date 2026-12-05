// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import ru.h1karo.sharecontrol.core.blocks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.BlockMarkEdit
import ru.h1karo.sharecontrol.core.blocks.BlockMarkEditResult
import ru.h1karo.sharecontrol.core.blocks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.ClearBlockMarkResult
import ru.h1karo.sharecontrol.core.blocks.StoredMarkSetResult
import ru.h1karo.sharecontrol.paper.blocks.ChunkMarkData.StoredRecord

/** Conditional per-coordinate PDC record operations shared by Paper block-mark callers. */
internal class ChunkBlockMarkRecords(
    private val isMultipart: (String) -> Boolean,
) {
    private val data = ChunkMarkData()

    fun read(
        container: PersistentDataContainer,
        key: NamespacedKey,
        observedMaterialKey: String,
    ): BlockMarkReadResult =
        when (val record = data.read(container, key)) {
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
        when (val record = data.read(container, key)) {
            StoredRecord.Empty -> {
                writePlacement(container, key, observedMaterialKey, attribution, previousBytes = null)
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
        val record = data.read(container, key)
        if (record == StoredRecord.Unavailable) {
            return StoredMarkSetResult.Unavailable
        }

        val previous = record as? StoredRecord.Available
        return if (previous?.mark == expectedMark) {
            writePlacement(container, key, observedMaterialKey, attribution, previous?.encoded)
        } else {
            StoredMarkSetResult.MaterialChanged
        }
    }

    fun editBlockMark(
        container: PersistentDataContainer,
        key: NamespacedKey,
        observedMaterialKey: String,
        expectedMark: BlockMark?,
        edit: BlockMarkEdit,
    ): BlockMarkEditResult.Stored {
        val record = data.read(container, key)
        val previous = record as? StoredRecord.Available

        return when {
            record == StoredRecord.Unavailable -> {
                BlockMarkEditResult.Unavailable
            }

            previous?.mark != expectedMark -> {
                BlockMarkEditResult.RecordChanged
            }

            concernsMultipartBlock(observedMaterialKey, expectedMark) -> {
                BlockMarkEditResult.MultiPosition
            }

            else -> {
                when (edit) {
                    is BlockMarkEdit.Mark -> mark(container, key, observedMaterialKey, edit.attribution, previous)
                    BlockMarkEdit.Clear -> unmark(container, key, previous)
                }
            }
        }
    }

    private fun concernsMultipartBlock(
        observedMaterialKey: String,
        expectedMark: BlockMark?,
    ): Boolean = isMultipart(observedMaterialKey) || expectedMark?.materialKey?.let(isMultipart) == true

    private fun mark(
        container: PersistentDataContainer,
        key: NamespacedKey,
        materialKey: String,
        attribution: BlockAttribution,
        previous: StoredRecord.Available?,
    ): BlockMarkEditResult.Stored {
        if (previous?.mark?.materialKey == materialKey) {
            return BlockMarkEditResult.Unchanged
        }

        val mark = data.write(container, key, materialKey, attribution, previous?.encoded)
        return if (mark == null) {
            BlockMarkEditResult.Unavailable
        } else {
            BlockMarkEditResult.Changed(previous?.mark, mark)
        }
    }

    private fun unmark(
        container: PersistentDataContainer,
        key: NamespacedKey,
        previous: StoredRecord.Available?,
    ): BlockMarkEditResult.Stored {
        if (previous == null) {
            return BlockMarkEditResult.Unchanged
        }

        return if (data.remove(container, key, previous.encoded) == ClearBlockMarkResult.Cleared) {
            BlockMarkEditResult.Changed(previous.mark, null)
        } else {
            BlockMarkEditResult.Unavailable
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
        when (val record = data.read(container, key)) {
            StoredRecord.Empty -> {
                ClearBlockMarkResult.AlreadyUnmarked
            }

            StoredRecord.Unavailable -> {
                ClearBlockMarkResult.Unavailable
            }

            is StoredRecord.Available -> {
                if (matches(record.mark)) {
                    data.remove(container, key, record.encoded)
                } else {
                    ClearBlockMarkResult.MaterialMismatch
                }
            }
        }

    private fun writePlacement(
        container: PersistentDataContainer,
        key: NamespacedKey,
        materialKey: String,
        attribution: BlockAttribution,
        previousBytes: ByteArray?,
    ): StoredMarkSetResult =
        if (data.write(container, key, materialKey, attribution, previousBytes) != null) {
            StoredMarkSetResult.Marked
        } else {
            StoredMarkSetResult.Unavailable
        }
}
