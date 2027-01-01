// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import org.bukkit.command.CommandSender
import ru.h1karo.sharecontrol.command.CommandContext

internal fun interface PaperBranch {
    /** Use the original sender only during synchronous dispatch on the server thread. */
    fun execute(
        invocation: Invocation,
        arguments: List<String>,
    ): Boolean

    class Invocation(
        val context: CommandContext,
        val sender: CommandSender,
    )
}
