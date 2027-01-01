// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import com.google.inject.Guice
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.paper.lifecycle.PaperStartup

class ShareControlPlugin : JavaPlugin() {
    private var startup: PaperStartup? = null

    override fun onEnable() {
        val injector = Guice.createInjector(paperModules(this))
        val enablement = injector.getInstance(PaperStartup::class.java)
        startup = enablement
        enablement.start()
    }

    override fun onDisable() {
        val enablement = startup
        startup = null
        enablement?.stop()
    }
}
