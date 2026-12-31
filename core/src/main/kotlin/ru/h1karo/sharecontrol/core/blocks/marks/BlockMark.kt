// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks

import java.util.UUID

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
