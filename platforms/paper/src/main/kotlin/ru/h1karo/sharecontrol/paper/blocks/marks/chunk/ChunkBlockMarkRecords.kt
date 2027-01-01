// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.marks.chunk

import org.bukkit.NamespacedKey
import org.bukkit.persistence.PersistentDataContainer
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMark
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkConflictException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEdit
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkEditResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkReadResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarkUnavailableException
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.paper.blocks.marks.chunk.ChunkMarkData.StoredRecord

/** Conditional per-coordinate PDC record operations shared by Paper block-mark callers. */
internal class ChunkBlockMarkRecords(
    private val isStoredMaterialMultipart: (String) -> Boolean,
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

    fun recordPlacement(
        container: PersistentDataContainer,
        key: NamespacedKey,
        observedMaterialKey: String,
        attribution: BlockAttribution,
        expectedMark: BlockMarks.Expected,
    ) {
        val previous = requireExpectedState(container, key, expectedMark)
        data.write(container, key, observedMaterialKey, attribution, previous?.encoded)
    }

    fun editBlockMark(
        container: PersistentDataContainer,
        key: NamespacedKey,
        live: LiveBlockShape,
        expectedMark: BlockMarks.Expected,
        edit: BlockMarkEdit,
    ): BlockMarkEditResult.Stored {
        val previous = requireExpectedState(container, key, expectedMark)
        if (live.multipart || previous?.mark?.materialKey?.let(isStoredMaterialMultipart) == true) {
            throw BlockMarkConflictException(BlockMarkConflictException.Reason.MULTIPLE_POSITIONS)
        }

        return when (edit) {
            is BlockMarkEdit.Mark -> mark(container, key, live.materialKey, edit.attribution, previous)
            BlockMarkEdit.Clear -> unmark(container, key, previous)
        }
    }

    private fun requireExpectedState(
        container: PersistentDataContainer,
        key: NamespacedKey,
        expected: BlockMarks.Expected,
    ): StoredRecord.Available? {
        val previous =
            when (val record = data.read(container, key)) {
                StoredRecord.Empty -> null
                StoredRecord.Unavailable -> throw BlockMarkUnavailableException()
                is StoredRecord.Available -> record
            }

        val matches =
            when (expected) {
                BlockMarks.Expected.Absent -> previous == null
                is BlockMarks.Expected.Present -> previous?.mark == expected.mark
            }

        if (!matches) {
            throw BlockMarkConflictException(BlockMarkConflictException.Reason.MARK_CHANGED)
        }

        return previous
    }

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
        return BlockMarkEditResult.Changed(previous?.mark, mark)
    }

    private fun unmark(
        container: PersistentDataContainer,
        key: NamespacedKey,
        previous: StoredRecord.Available?,
    ): BlockMarkEditResult.Stored {
        if (previous == null) {
            return BlockMarkEditResult.Unchanged
        }

        data.remove(container, key, previous.encoded)
        return BlockMarkEditResult.Changed(previous.mark, null)
    }

    fun clearBlockMark(
        container: PersistentDataContainer,
        key: NamespacedKey,
        expectedMark: BlockMark,
    ) {
        val previous = requireExpectedState(container, key, BlockMarks.Expected.Present(expectedMark))
        data.remove(container, key, checkNotNull(previous).encoded)
    }

    data class LiveBlockShape(
        val materialKey: String,
        val multipart: Boolean,
    )
}
