// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks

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
