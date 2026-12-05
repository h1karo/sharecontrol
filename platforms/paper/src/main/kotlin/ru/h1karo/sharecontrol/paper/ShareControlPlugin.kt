// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import com.google.inject.Guice
import com.google.inject.Module
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.command.CommandsModule
import ru.h1karo.sharecontrol.messages.MessagesModule
import ru.h1karo.sharecontrol.paper.blocks.BlockOriginModule
import ru.h1karo.sharecontrol.paper.command.BaseCommandsModule
import ru.h1karo.sharecontrol.paper.command.BlockMarkCommandsModule
import ru.h1karo.sharecontrol.paper.command.ConfigCommandsModule
import ru.h1karo.sharecontrol.paper.config.ConfigurationModule
import ru.h1karo.sharecontrol.paper.worldpolicy.WorldPolicyModule
import ru.h1karo.sharecontrol.runtime.PluginRuntime
import ru.h1karo.sharecontrol.runtime.RuntimeModule
import ru.h1karo.sharecontrol.updates.guice.UpdatesModule

class ShareControlPlugin : JavaPlugin() {
    private var runtime: PluginRuntime? = null

    override fun onEnable() {
        val injector = Guice.createInjector(pluginModules())
        val pluginRuntime = injector.getInstance(PluginRuntime::class.java)
        runtime = pluginRuntime
        pluginRuntime.start()
    }

    override fun onDisable() {
        val pluginRuntime = runtime
        runtime = null
        pluginRuntime?.stop()
    }

    private fun pluginModules(): List<Module> =
        listOf(
            PaperModule { this },
            RuntimeModule(),
            CommandsModule(),
            ConfigurationModule(),
            MessagesModule(),
            WorldPolicyModule(),
            BlockOriginModule(),
            BaseCommandsModule { pluginMeta.version },
            BlockMarkCommandsModule(),
            ConfigCommandsModule(),
            UpdatesModule(),
        )
}
