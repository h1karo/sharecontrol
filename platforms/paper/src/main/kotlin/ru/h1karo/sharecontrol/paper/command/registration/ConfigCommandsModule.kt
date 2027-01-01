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
import ru.h1karo.sharecontrol.paper.config.runtime.ReloadConfiguration
import ru.h1karo.sharecontrol.paper.config.runtime.ReloadConfiguration.RejectedException

internal class ConfigCommandsModule : AbstractModule() {
    override fun configure() {
        Multibinder
            .newSetBinder(binder(), ActionPermission::class.java)
            .addBinding()
            .toInstance(RELOAD)
        Multibinder
            .newSetBinder(binder(), MessageDomain::class.java)
            .addBinding()
            .toInstance(RELOAD_MESSAGES)
    }

    @ProvidesIntoMap
    @StringMapKey("reload")
    fun reload(
        configuration: ReloadConfiguration,
        authorizer: CommandAuthorizer,
    ): PaperBranch =
        PaperBranch { invocation, arguments ->
            if (arguments.isNotEmpty()) {
                return@PaperBranch false
            }

            val context = invocation.context
            authorizer.authorize(context, RELOAD.node, BaseMessages.denied()) {
                val warnings =
                    try {
                        configuration.reload()
                    } catch (failure: RejectedException) {
                        context.reply(Message("config", "reload-rejected", mapOf("reason" to failure.detail)))
                        return@authorize
                    }

                context.reply(reloadReply(warnings))
            }

            true
        }

    private fun reloadReply(warnings: Int): Message =
        if (warnings == 0) {
            Message("config", "reloaded")
        } else {
            Message("config", "reloaded-with-warnings", mapOf("warnings" to warnings.toString()))
        }

    private companion object {
        val RELOAD =
            ActionPermission(
                node = "sharecontrol.command.reload",
                default = PermissionDefault.OPERATORS,
                allowedSenders = PermissionSender.entries.toSet(),
            )
        val RELOAD_MESSAGES =
            MessageDomain(
                name = "config",
                resourceOwner = ConfigCommandsModule::class.java,
                expectedArguments =
                    mapOf(
                        "reloaded" to emptySet(),
                        "reloaded-with-warnings" to setOf("warnings"),
                        "reload-rejected" to setOf("reason"),
                    ),
            )
    }
}
