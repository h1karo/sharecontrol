// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import com.google.inject.Guice
import com.google.inject.Module
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.command.CommandsModule
import ru.h1karo.sharecontrol.messages.LocaleMaintenance
import ru.h1karo.sharecontrol.messages.MessagesModule
import ru.h1karo.sharecontrol.paper.blocks.BlockOriginModule
import ru.h1karo.sharecontrol.paper.command.BaseCommandsModule
import ru.h1karo.sharecontrol.paper.command.BlockMarkCommandsModule
import ru.h1karo.sharecontrol.paper.command.ConfigCommandsModule
import ru.h1karo.sharecontrol.paper.command.LocaleCommandsModule
import ru.h1karo.sharecontrol.paper.config.ConfigurationModule
import ru.h1karo.sharecontrol.paper.event.profiles.ProfileModule
import ru.h1karo.sharecontrol.paper.event.restrictions.ProductionModule
import ru.h1karo.sharecontrol.paper.event.restrictions.transfer.TransferModule
import ru.h1karo.sharecontrol.paper.worldpolicy.WorldPolicyModule
import ru.h1karo.sharecontrol.runtime.PluginRuntime
import ru.h1karo.sharecontrol.runtime.RuntimeModule
import ru.h1karo.sharecontrol.updates.guice.UpdatesModule
import java.io.IOException
import java.util.logging.Level

class ShareControlPlugin : JavaPlugin() {
    private var runtime: PluginRuntime? = null

    override fun onEnable() {
        val injector = Guice.createInjector(pluginModules())
        val pluginRuntime = injector.getInstance(PluginRuntime::class.java)
        runtime = pluginRuntime
        pluginRuntime.start()
        recordStartedReference(injector.getInstance(LocaleMaintenance::class.java))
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
            ProfileModule(),
            TransferModule(),
            BlockOriginModule(),
            ProductionModule(),
            BaseCommandsModule { pluginMeta.version },
            BlockMarkCommandsModule(),
            ConfigCommandsModule(),
            LocaleCommandsModule(),
            UpdatesModule(),
        )

    private fun recordStartedReference(maintenance: LocaleMaintenance) {
        try {
            maintenance.recordStartedReference()
        } catch (failure: IOException) {
            logger.log(Level.WARNING, "Cannot record the started English message reference.", failure)
        }
    }
}
