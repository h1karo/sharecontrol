// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import com.google.inject.Guice
import com.google.inject.Injector
import com.google.inject.Module
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.command.CommandsModule
import ru.h1karo.sharecontrol.command.RootCommand
import ru.h1karo.sharecontrol.messages.MessageLocaleProvider
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.MessagesLifecycle
import ru.h1karo.sharecontrol.messages.MessagesModule
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.blocks.BlockOriginModule
import ru.h1karo.sharecontrol.paper.command.BaseCommandsModule
import ru.h1karo.sharecontrol.paper.command.BlockMarkCommandsModule
import ru.h1karo.sharecontrol.paper.worldpolicy.WorldPolicyModule
import ru.h1karo.sharecontrol.runtime.PluginRuntime
import ru.h1karo.sharecontrol.runtime.RuntimeModule
import ru.h1karo.sharecontrol.updates.guice.UpdatesModule

class ShareControlPlugin : JavaPlugin() {
    private val replySession = PaperReplySession()
    private var runtime: PluginRuntime? = null

    override fun onEnable() {
        val sessionId = replySession.begin()
        val injector = Guice.createInjector(pluginModules())
        val rootCommand = resolveRootCommandAfterCatalogValidation(injector)
        val pluginRuntime = injector.getInstance(PluginRuntime::class.java)
        runtime = pluginRuntime
        pluginRuntime.start()

        registerRootCommand(injector, rootCommand, sessionId)
    }

    override fun onDisable() {
        replySession.invalidate()
        runtime?.stop()
    }

    private fun pluginModules(): List<Module> =
        listOf(
            PaperModule(this),
            RuntimeModule(),
            CommandsModule(),
            MessagesModule(),
            WorldPolicyModule(),
            BlockOriginModule(),
            BaseCommandsModule { pluginMeta.version },
            BlockMarkCommandsModule(),
            UpdatesModule(),
        )

    private fun registerRootCommand(
        injector: Injector,
        rootCommand: RootCommand,
        sessionId: Long,
    ) {
        if (rootCommand.branchNames.isEmpty()) {
            return
        }

        registerCommand(
            "sc",
            "ShareControl commands",
            listOf("sharecontrol"),
            PaperRootCommand(
                plugin = this,
                rootCommand = rootCommand,
                access = injector.getInstance(PaperAccess::class.java),
                messages = injector.getInstance(MessageService::class.java),
                localeProvider = injector.getInstance(MessageLocaleProvider::class.java),
                isCurrentSession = { replySession.isCurrent(sessionId) },
            ),
        )
    }
}

internal fun resolveRootCommandAfterCatalogValidation(injector: Injector): RootCommand {
    injector.getInstance(MessagesLifecycle::class.java).start()
    return injector.getInstance(RootCommand::class.java)
}
