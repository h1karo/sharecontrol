// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import com.google.inject.AbstractModule
import org.bukkit.Server
import org.bukkit.plugin.java.JavaPlugin

internal class PaperModule(
    private val plugin: JavaPlugin,
) : AbstractModule() {
    override fun configure() {
        bind(JavaPlugin::class.java).toInstance(plugin)
        bind(Server::class.java).toInstance(plugin.server)
    }
}
