// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks

import ru.h1karo.sharecontrol.core.blocks.BlockPosition

/**
 * Server-thread access to chunk records. Writes compare the full expected record before any
 * mutation or no-op. A missing, unreadable or unsupported store never establishes absence.
 */
interface BlockMarks {
    sealed interface Expected {
        data object Absent : Expected

        data class Present(
            val mark: BlockMark,
        ) : Expected
    }

    fun read(
        position: BlockPosition,
        observedMaterialKey: String,
    ): BlockMarkReadResult

    /**
     * Correct a single live block. Preserve multipart structures and unchanged record bytes.
     *
     * @throws BlockMarkConflictException if reserved, changed or found to span multiple positions at write time.
     * @throws BlockMarkUnavailableException if storage cannot verify or apply the write.
     */
    @Throws(BlockMarkConflictException::class, BlockMarkUnavailableException::class)
    fun editBlockMark(
        position: BlockPosition,
        observedMaterialKey: String,
        expectedMark: Expected,
        edit: BlockMarkEdit,
    ): BlockMarkEditResult.Stored

    /**
     * Record a confirmed placement with a fresh revision even for the same material and builder.
     *
     * @throws BlockMarkConflictException if the material or record changed.
     * @throws BlockMarkUnavailableException if storage cannot verify or apply the write.
     */
    @Throws(BlockMarkConflictException::class, BlockMarkUnavailableException::class)
    fun recordPlacement(
        position: BlockPosition,
        observedMaterialKey: String,
        attribution: BlockAttribution,
        expectedMark: Expected,
    )

    /**
     * Remove the exact record after confirmed removal, regardless of the current live material.
     *
     * @throws BlockMarkConflictException if the record differs or is absent.
     * @throws BlockMarkUnavailableException if storage cannot verify or apply the write.
     */
    @Throws(BlockMarkConflictException::class, BlockMarkUnavailableException::class)
    fun clearBlockMark(
        position: BlockPosition,
        expectedMark: BlockMark,
    )
}
