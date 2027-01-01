// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import com.google.inject.Guice
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.paper.lifecycle.PaperStartup
import ru.h1karo.sharecontrol.runtime.PluginRuntime

class ShareControlPlugin : JavaPlugin() {
    private var runtime: PluginRuntime? = null

    override fun onEnable() {
        val injector = Guice.createInjector(paperModules(this))
        val pluginRuntime = injector.getInstance(PluginRuntime::class.java)
        runtime = pluginRuntime
        injector.getInstance(PaperStartup::class.java).start(pluginRuntime)
    }

    override fun onDisable() {
        val pluginRuntime = runtime
        runtime = null
        pluginRuntime?.stop()
    }
}
