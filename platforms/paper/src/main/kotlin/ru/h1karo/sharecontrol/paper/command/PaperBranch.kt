// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.paper.command.blocks.BlockCommandTarget

internal fun interface PaperBranch {
    /** Resolve the sender's target on the server thread only after input and permission checks. */
    fun execute(
        context: CommandContext,
        arguments: List<String>,
        resolveTarget: () -> BlockCommandTarget,
    ): Boolean
}
