// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks

sealed interface BlockMarkEdit {
    data class Mark(
        val attribution: BlockAttribution,
    ) : BlockMarkEdit

    data object Clear : BlockMarkEdit
}
