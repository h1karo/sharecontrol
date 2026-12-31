// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks.batch

enum class BlockMarkBatchRejection {
    INCOMPLETE_OBJECT,
    DUPLICATE_POSITION,
    MATERIAL_CHANGED,
    UNAVAILABLE,
    CONFLICTING_MARK,
    INELIGIBLE_MATERIAL,
    CROSS_CHUNK_WRITE,
}
