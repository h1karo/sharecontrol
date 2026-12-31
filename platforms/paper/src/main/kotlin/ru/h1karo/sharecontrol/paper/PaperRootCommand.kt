// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import io.papermc.paper.command.brigadier.BasicCommand
import io.papermc.paper.command.brigadier.CommandSourceStack
import org.bukkit.FluidCollisionMode
import org.bukkit.Tag
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.plugin.IllegalPluginAccessException
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.command.RootCommand
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.blocks.marks.BlockAttribution
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.blocks.isVanillaOre
import ru.h1karo.sharecontrol.paper.blocks.position.position
import ru.h1karo.sharecontrol.paper.command.BaseMessages
import ru.h1karo.sharecontrol.paper.command.BlockCommandContext
import ru.h1karo.sharecontrol.paper.command.BlockCommandTarget
import ru.h1karo.sharecontrol.paper.delivery.deliverMessage
import ru.h1karo.sharecontrol.paper.delivery.messageLocale
import java.util.Locale

internal class PaperRootCommand(
    private val plugin: JavaPlugin,
    private val rootCommand: RootCommand,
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
        val handled = rootCommand.execute(context, args.toList())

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

private class PaperCommandContext(
    private val plugin: JavaPlugin,
    private val sender: CommandSender,
    private val access: PaperAccess,
    private val messages: MessageService,
    private val canDeliver: () -> Boolean,
) : BlockCommandContext {
    override fun checkPermissionAndReportFailure(permission: String): Boolean {
        val result = access.checkCommand(sender, permission)
        access.reportFailure(permission, result)
        return result == ActionAccessResult.Allowed
    }

    override fun findBlockTarget(): BlockCommandTarget {
        val player = sender as? Player ?: return BlockCommandTarget.NoPlayer
        val block = player.getTargetBlockExact(BLOCK_COMMAND_REACH, FluidCollisionMode.NEVER)
        val material = block?.type
        return if (block == null || material == null || material.isAir) {
            BlockCommandTarget.NoBlock
        } else {
            BlockCommandTarget.Found(
                position = block.position(),
                worldName = block.world.name,
                materialKey = material.key.key,
                actorName = player.name,
                actor = BlockAttribution(player.uniqueId),
                isOre = material.isVanillaOre() || Tag.ORES.isTagged(material),
            )
        }
    }

    override fun reply(message: Message) {
        if (!canDeliver()) {
            return
        }

        if (plugin.server.isPrimaryThread) {
            sendIfAvailable(message)
        } else {
            try {
                plugin.server.scheduler.runTask(plugin, deferredReply(message, ::sendIfAvailable))
            } catch (_: IllegalPluginAccessException) {
                // A shutdown may begin after the enabled check and before scheduling.
            }
        }
    }

    private fun sendIfAvailable(message: Message) {
        val senderDisconnected = sender is Player && !sender.isConnected

        if (!canDeliver() || senderDisconnected) {
            return
        }

        deliverMessage(messages.resolve(message, sender.messageLocale()), sender, plugin.logger)
    }

    private companion object {
        const val BLOCK_COMMAND_REACH = 5
    }
}

internal fun deferredReply(
    message: Message,
    deliver: (Message) -> Unit,
): Runnable {
    val queued = message.copy(arguments = message.arguments.toMap())
    return Runnable { deliver(queued) }
}
