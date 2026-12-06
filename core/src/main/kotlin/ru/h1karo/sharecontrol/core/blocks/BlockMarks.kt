// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks

import ru.h1karo.sharecontrol.core.context.WorldId
import java.util.UUID

/** A world-scoped block coordinate. The Y coordinate is kept without normalization. */
data class BlockPosition(
    val world: WorldId,
    val x: Int,
    val y: Int,
    val z: Int,
)

/** Attribution available when a player places a Creative-origin block. */
data class BlockAttribution(
    val playerId: UUID,
)

/** The durable facts recorded for a Creative-origin block. Legacy records have no revision. */
data class BlockMark(
    val materialKey: String,
    val attribution: BlockAttribution,
    val revision: UUID? = null,
) {
    init {
        require(materialKey.isNotBlank()) { "A mark requires a stable material key" }
    }
}

/** Read results distinguish a valid empty position from mismatched or unreadable data. */
sealed interface BlockMarkReadResult {
    data object Unmarked : BlockMarkReadResult

    data class Marked(
        val mark: BlockMark,
    ) : BlockMarkReadResult

    data class MaterialMismatch(
        val mark: BlockMark,
    ) : BlockMarkReadResult

    data object Unavailable : BlockMarkReadResult
}

sealed interface StoredMarkSetResult {
    data object Marked : StoredMarkSetResult

    data object AlreadyMarked : StoredMarkSetResult

    data object MaterialChanged : StoredMarkSetResult

    data object Unavailable : StoredMarkSetResult
}

sealed interface SetBlockMarkResult {
    data object Marked : SetBlockMarkResult

    data object AlreadyMarked : SetBlockMarkResult

    data object IneligibleMaterial : SetBlockMarkResult

    data object MaterialChanged : SetBlockMarkResult

    data object Unavailable : SetBlockMarkResult
}

sealed interface ClearBlockMarkResult {
    data object Cleared : ClearBlockMarkResult

    data object AlreadyUnmarked : ClearBlockMarkResult

    data object MaterialMismatch : ClearBlockMarkResult

    data object RequiresBatch : ClearBlockMarkResult

    data object Unavailable : ClearBlockMarkResult
}

sealed interface BlockMarkEdit {
    data class Mark(
        val attribution: BlockAttribution,
    ) : BlockMarkEdit

    data object Clear : BlockMarkEdit
}

sealed interface BlockMarkEditResult {
    sealed interface Stored : BlockMarkEditResult

    data class Changed(
        val before: BlockMark?,
        val after: BlockMark?,
    ) : Stored

    data object Unchanged : Stored

    data class IneligibleMaterial(
        val reason: CreativeMaterialDenialReason,
    ) : BlockMarkEditResult

    data object StaleUnsupportedOre : BlockMarkEditResult

    data object MaterialChanged : Stored

    data object RecordChanged : Stored

    data object MultiPosition : Stored

    data object Unavailable : Stored
}

/**
 * Authoritative chunk-backed mark store. Implementations compare conditions and mutate atomically
 * on the server thread. Unavailable includes unreadable and unknown-format records.
 */
interface BlockMarks {
    fun read(
        position: BlockPosition,
        observedMaterialKey: String,
    ): BlockMarkReadResult

    fun setBlockMark(
        position: BlockPosition,
        observedMaterialKey: String,
        attribution: BlockAttribution,
    ): StoredMarkSetResult

    /**
     * Applies a one-position correction only while the live material and full decoded record,
     * including the revision, match the supplied snapshot. A null record expects an empty
     * position. A readable stale record can be replaced or cleared. Unreadable records are
     * preserved. Compare the snapshot even when the requested edit would be a no-op.
     * Reject edits to an individual part of a multipart block.
     */
    fun editBlockMark(
        position: BlockPosition,
        observedMaterialKey: String,
        expectedMark: BlockMark?,
        edit: BlockMarkEdit,
    ): BlockMarkEditResult.Stored

    /**
     * Records a new placement, replacing only the observed prior mark.
     * A null expected mark requires an empty record. Each accepted placement gets a new revision.
     */
    fun recordPlacement(
        position: BlockPosition,
        observedMaterialKey: String,
        attribution: BlockAttribution,
        expectedMark: BlockMark?,
    ): StoredMarkSetResult

    /** expectedMaterialKey is the material in the record, even when the world block was removed. */
    fun clearBlockMark(
        position: BlockPosition,
        expectedMaterialKey: String,
    ): ClearBlockMarkResult

    /** Returns MaterialMismatch if any part of the current record differs from the expected mark. */
    fun clearBlockMark(
        position: BlockPosition,
        expectedMark: BlockMark,
    ): ClearBlockMarkResult
}
