// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command.registration

import com.google.inject.AbstractModule
import com.google.inject.multibindings.Multibinder
import com.google.inject.multibindings.ProvidesIntoMap
import com.google.inject.multibindings.StringMapKey
import ru.h1karo.sharecontrol.command.CommandAuthorizer
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionDefault
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionSender
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.paper.command.BaseMessages
import ru.h1karo.sharecontrol.paper.command.PaperBranch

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
    fun help(authorizer: CommandAuthorizer): PaperBranch = replyBranch(HELP, authorizer, BaseMessages::help)

    @ProvidesIntoMap
    @StringMapKey("version")
    fun version(authorizer: CommandAuthorizer): PaperBranch = replyBranch(VERSION, authorizer, ::versionMessage)

    private fun versionMessage(): Message = BaseMessages.version(installedVersion())

    private fun replyBranch(
        action: ActionPermission,
        authorizer: CommandAuthorizer,
        message: () -> Message,
    ): PaperBranch =
        PaperBranch { invocation, arguments ->
            if (arguments.isNotEmpty()) {
                return@PaperBranch false
            }

            val context = invocation.context
            authorizer.authorize(context, action.node, BaseMessages.denied()) {
                context.reply(message())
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
