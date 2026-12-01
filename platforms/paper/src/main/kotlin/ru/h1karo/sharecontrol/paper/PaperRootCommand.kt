// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import io.papermc.paper.command.brigadier.BasicCommand
import io.papermc.paper.command.brigadier.CommandSourceStack
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.plugin.IllegalPluginAccessException
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.command.RootCommand
import java.util.Locale

internal class PaperRootCommand(
    private val plugin: JavaPlugin,
    private val rootCommand: RootCommand,
    private val replySession: PaperReplySession,
    private val sessionId: Long,
) : BasicCommand {
    override fun canUse(sender: CommandSender): Boolean = isActive() && super<BasicCommand>.canUse(sender)

    override fun execute(
        commandSourceStack: CommandSourceStack,
        args: Array<String>,
    ) {
        if (!isActive()) {
            return
        }

        val context = PaperCommandContext(plugin, commandSourceStack.sender, replySession, sessionId)
        val handled = rootCommand.execute(context, args.toList())

        if (!handled) {
            context.reply("Usage: /sc <${rootCommand.branchNames.sorted().joinToString("|")}>")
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

    private fun isActive(): Boolean = plugin.isEnabled && replySession.isCurrent(sessionId)
}

private class PaperCommandContext(
    private val plugin: JavaPlugin,
    private val sender: CommandSender,
    private val replySession: PaperReplySession,
    private val sessionId: Long,
) : CommandContext {
    override val locale: Locale =
        if (sender is Player) {
            sender.locale()
        } else {
            Locale.ENGLISH
        }

    override fun hasPermission(permission: String): Boolean = sender.hasPermission(permission)

    override fun reply(message: String) {
        if (!canDeliver()) {
            return
        }

        if (plugin.server.isPrimaryThread) {
            sendIfAvailable(message)
        } else {
            try {
                plugin.server.scheduler.runTask(plugin, Runnable { sendIfAvailable(message) })
            } catch (_: IllegalPluginAccessException) {
                // A shutdown may begin after the enabled check and before scheduling.
            }
        }
    }

    private fun sendIfAvailable(message: String) {
        val senderDisconnected = sender is Player && !sender.isConnected

        if (!canDeliver() || senderDisconnected) {
            return
        }

        sender.sendPlainMessage(message)
    }

    private fun canDeliver(): Boolean = plugin.isEnabled && replySession.isCurrent(sessionId)
}
