// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.core.blocks.marks.BlockPosition

internal interface BlockCommandContext : CommandContext {
    /** Looks up the current target on the server thread after authorization. */
    fun findBlockTarget(): BlockCommandTarget
}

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
