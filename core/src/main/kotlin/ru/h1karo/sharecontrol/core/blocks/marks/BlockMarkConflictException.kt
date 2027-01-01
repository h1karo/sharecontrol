// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks

/** Expected refusal of a conditional single-position write. */
class BlockMarkConflictException(
    val reason: Reason,
) : RuntimeException(reason.name) {
    enum class Reason {
        MATERIAL_CHANGED,
        MARK_CHANGED,
        CHANGE_PENDING,
        MULTIPLE_POSITIONS,
    }
}
