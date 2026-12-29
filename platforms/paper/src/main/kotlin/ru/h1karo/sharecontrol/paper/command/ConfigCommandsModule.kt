// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.command

import com.google.inject.AbstractModule
import com.google.inject.multibindings.Multibinder
import com.google.inject.multibindings.ProvidesIntoMap
import com.google.inject.multibindings.StringMapKey
import ru.h1karo.sharecontrol.command.CommandAuthorizer
import ru.h1karo.sharecontrol.command.CommandBranch
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionDefault
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionSender
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.paper.config.ConfigurationReloadListener
import ru.h1karo.sharecontrol.paper.config.PaperConfiguration
import ru.h1karo.sharecontrol.paper.config.ReloadResult

internal class ConfigCommandsModule : AbstractModule() {
    override fun configure() {
        Multibinder.newSetBinder(binder(), ConfigurationReloadListener::class.java)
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
        configuration: PaperConfiguration,
        authorizer: CommandAuthorizer,
        listeners: Set<@JvmSuppressWildcards ConfigurationReloadListener>,
    ): CommandBranch =
        CommandBranch { context, arguments ->
            if (arguments.isNotEmpty()) {
                return@CommandBranch false
            }

            authorizer.authorize(context, RELOAD.node, BaseMessages.denied()) {
                val result = configuration.reload()
                if (result is ReloadResult.Applied) {
                    listeners.forEach(ConfigurationReloadListener::onConfigurationReload)
                }

                context.reply(reloadReply(result))
            }
            true
        }

    private fun reloadReply(result: ReloadResult): Message =
        when (result) {
            is ReloadResult.Applied -> {
                if (result.warnings == 0) {
                    Message("config", "reloaded")
                } else {
                    Message("config", "reloaded-with-warnings", mapOf("warnings" to result.warnings.toString()))
                }
            }

            is ReloadResult.Rejected -> {
                Message("config", "reload-rejected", mapOf("reason" to result.detail))
            }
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
