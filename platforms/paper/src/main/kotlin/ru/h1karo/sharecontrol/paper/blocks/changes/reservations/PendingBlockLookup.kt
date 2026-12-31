// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.changes.reservations

import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition

/** Read-only view of the same block changes guarded by listeners and the chunk-backed store. */
internal fun interface PendingBlockLookup {
    fun contains(position: BlockPosition): Boolean
}
