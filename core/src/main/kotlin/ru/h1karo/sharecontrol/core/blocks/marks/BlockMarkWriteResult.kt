// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks

sealed interface BlockMarkWriteResult {
    data class Changed(
        val before: BlockMark?,
        val after: BlockMark?,
    ) : BlockMarkWriteResult

    data object Unchanged : BlockMarkWriteResult
}
