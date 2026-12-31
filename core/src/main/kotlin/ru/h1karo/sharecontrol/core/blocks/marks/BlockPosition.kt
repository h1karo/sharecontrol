// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.blocks.marks

import ru.h1karo.sharecontrol.core.context.WorldId

/** A world-scoped block coordinate. The Y coordinate is kept without normalization. */
data class BlockPosition(
    val world: WorldId,
    val x: Int,
    val y: Int,
    val z: Int,
)
