// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks.batch

sealed interface BlockMarkBatchWriteResult {
    data object Applied : BlockMarkBatchWriteResult

    data object Unchanged : BlockMarkBatchWriteResult

    data class Rejected(
        val reason: BlockMarkBatchRejection,
    ) : BlockMarkBatchWriteResult
}
