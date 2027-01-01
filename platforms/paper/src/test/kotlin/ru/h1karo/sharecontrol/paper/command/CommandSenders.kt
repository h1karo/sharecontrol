// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import org.bukkit.command.CommandSender
import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.paper.testing.proxy

internal fun CommandContext.invocation(): PaperBranch.Invocation {
    val sender = proxy(CommandSender::class.java) { error("Unexpected sender access: $it") }
    return PaperBranch.Invocation(this, sender)
}
