// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.position

import ru.h1karo.sharecontrol.core.context.WorldId

internal data class ChunkPosition(
    val world: WorldId,
    val x: Int,
    val z: Int,
)
