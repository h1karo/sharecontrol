// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.Singleton
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.runtime.StartupStage
import ru.h1karo.sharecontrol.runtime.bindLifecycle

internal class ConfigurationModule : AbstractModule() {
    override fun configure() {
        bind(ConfigurationState::class.java).`in`(Singleton::class.java)
        bind(PluginSettings::class.java).to(ConfigurationState::class.java)
        binder().bindLifecycle(StartupStage.LOAD, ConfigurationLifecycle::class.java)
    }

    @Provides
    fun provideConfigurationLifecycle(
        plugin: JavaPlugin,
        reader: WorldPolicyConfigReader,
        state: ConfigurationState,
    ): ConfigurationLifecycle =
        ConfigurationLifecycle(
            file = plugin.dataFolder.toPath().resolve("config.yml"),
            saveDefaultConfig = plugin::saveDefaultConfig,
            reader = reader,
            state = state,
            logger = plugin.logger,
        )
}
