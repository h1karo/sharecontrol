// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import com.google.inject.Guice
import com.google.inject.Module
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.command.CommandsModule
import ru.h1karo.sharecontrol.command.RootCommand
import ru.h1karo.sharecontrol.paper.blocks.BlockOriginModule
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
        val rootCommand = injector.getInstance(RootCommand::class.java)
        registerRootCommand(rootCommand, sessionId)

        val pluginRuntime = injector.getInstance(PluginRuntime::class.java)
        runtime = pluginRuntime
        pluginRuntime.start()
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
            WorldPolicyModule(),
            BlockOriginModule(),
            UpdatesModule(),
        )

    private fun registerRootCommand(
        rootCommand: RootCommand,
        sessionId: Long,
    ) {
        if (rootCommand.branchNames.isEmpty()) {
            return
        }

        registerCommand(
            "sc",
            "ShareControl commands",
            emptyList(),
            PaperRootCommand(this, rootCommand, replySession, sessionId),
        )
    }
}
