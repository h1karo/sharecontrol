// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import io.papermc.paper.command.brigadier.BasicCommand
import io.papermc.paper.command.brigadier.CommandSourceStack
import org.bukkit.command.CommandSender
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.command.blocks.PaperBlockTarget
import java.util.Locale

internal class PaperRootCommand(
    private val plugin: JavaPlugin,
    private val rootCommand: PaperCommands,
    private val access: PaperAccess,
    private val messages: MessageService,
    private val isCurrentSession: () -> Boolean,
) : BasicCommand {
    override fun canUse(sender: CommandSender): Boolean = isActive() && super<BasicCommand>.canUse(sender)

    override fun execute(
        commandSourceStack: CommandSourceStack,
        args: Array<String>,
    ) {
        if (!isActive()) {
            return
        }

        val sender = commandSourceStack.sender
        val context = PaperCommandContext(plugin, sender, access, messages, ::isActive)
        val handled = rootCommand.execute(context, args.toList(), PaperBlockTarget(sender)::resolve)

        if (!handled) {
            val branches = rootCommand.branchNames.sorted().joinToString("|")
            context.reply(BaseMessages.usage(branches))
        }
    }

    override fun suggest(
        commandSourceStack: CommandSourceStack,
        args: Array<String>,
    ): Collection<String> {
        if (!isActive() || args.size != 1) {
            return emptyList()
        }

        val prefix = args.single().lowercase(Locale.ROOT)
        return rootCommand.branchNames.filter { branchName ->
            branchName.lowercase(Locale.ROOT).startsWith(prefix)
        }
    }

    private fun isActive(): Boolean = plugin.isEnabled && isCurrentSession()
}
