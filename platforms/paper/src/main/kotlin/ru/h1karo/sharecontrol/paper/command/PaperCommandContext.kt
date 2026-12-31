// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.plugin.IllegalPluginAccessException
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.delivery.deliverMessage
import ru.h1karo.sharecontrol.paper.delivery.messageLocale

internal class PaperCommandContext(
    private val plugin: JavaPlugin,
    private val sender: CommandSender,
    private val access: PaperAccess,
    private val messages: MessageService,
    private val canDeliver: () -> Boolean,
) : CommandContext {
    override fun checkPermissionAndReportFailure(permission: String): Boolean {
        val result = access.checkCommand(sender, permission)
        access.reportFailure(permission, result)
        return result == ActionAccessResult.Allowed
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
}
