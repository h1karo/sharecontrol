// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import com.google.inject.AbstractModule
import com.google.inject.multibindings.Multibinder
import com.google.inject.multibindings.ProvidesIntoMap
import com.google.inject.multibindings.StringMapKey
import ru.h1karo.sharecontrol.command.CommandBranch
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.PermissionDefault
import ru.h1karo.sharecontrol.core.access.PermissionSender
import ru.h1karo.sharecontrol.messages.CommandAuthorizer
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageService

internal class BaseCommandsModule(
    private val installedVersion: () -> String,
) : AbstractModule() {
    override fun configure() {
        val actions = Multibinder.newSetBinder(binder(), ActionPermission::class.java)
        actions.addBinding().toInstance(HELP)
        actions.addBinding().toInstance(VERSION)

        Multibinder
            .newSetBinder(binder(), MessageDomain::class.java)
            .addBinding()
            .toInstance(BaseMessages.domain)
    }

    @ProvidesIntoMap
    @StringMapKey("help")
    fun help(
        messages: MessageService,
        authorizer: CommandAuthorizer,
    ): CommandBranch = replyBranch(HELP, messages, authorizer, BaseMessages::help)

    @ProvidesIntoMap
    @StringMapKey("version")
    fun version(
        messages: MessageService,
        authorizer: CommandAuthorizer,
    ): CommandBranch = replyBranch(VERSION, messages, authorizer) { BaseMessages.version(installedVersion()) }

    private fun replyBranch(
        action: ActionPermission,
        messages: MessageService,
        authorizer: CommandAuthorizer,
        message: () -> Message,
    ): CommandBranch =
        CommandBranch { context, arguments ->
            if (arguments.isNotEmpty()) {
                return@CommandBranch false
            }

            authorizer.authorize(context, action.node, BaseMessages.denied()) {
                context.reply(messages.render(message(), context.locale).text)
            }
            true
        }

    companion object {
        val HELP =
            ActionPermission(
                node = "sharecontrol.command.help",
                default = PermissionDefault.EVERYONE,
                allowedSenders = PermissionSender.entries.toSet(),
            )
        val VERSION =
            ActionPermission(
                node = "sharecontrol.command.version",
                default = PermissionDefault.EVERYONE,
                allowedSenders = PermissionSender.entries.toSet(),
            )
    }
}
