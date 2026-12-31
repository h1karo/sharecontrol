// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.blocks

import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition

internal sealed interface BlockCommandTarget {
    data object NoPlayer : BlockCommandTarget

    data object NoBlock : BlockCommandTarget

    data class Found(
        val position: BlockPosition,
        val worldName: String,
        val materialKey: String,
        val actorName: String,
        val actor: BlockAttribution,
        val isOre: Boolean,
    ) : BlockCommandTarget
}
