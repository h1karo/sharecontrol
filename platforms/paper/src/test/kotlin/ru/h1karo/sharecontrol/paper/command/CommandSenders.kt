// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import org.bukkit.command.CommandSender
import ru.h1karo.sharecontrol.command.CommandContext
import java.lang.reflect.Proxy

internal fun CommandContext.invocation(): PaperBranch.Invocation {
    val type = CommandSender::class.java
    val sender =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
            error("Unexpected sender access: ${method.name}")
        }
    return PaperBranch.Invocation(this, type.cast(sender))
}
