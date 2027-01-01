// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.config.runtime

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.messages.MessageSnapshotProvider
import ru.h1karo.sharecontrol.messages.catalog.MessageCatalogStore
import ru.h1karo.sharecontrol.messages.maintenance.LocaleMaintenance
import ru.h1karo.sharecontrol.messages.maintenance.LocaleStartupCompletion
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.runtime.StartupCompletion
import ru.h1karo.sharecontrol.runtime.StartupStage
import ru.h1karo.sharecontrol.runtime.bindLifecycle

internal class ConfigurationModule : AbstractModule() {
    override fun configure() {
        Multibinder.newSetBinder(binder(), ConfigurationReloadListener::class.java)
        bind(PluginSettings::class.java).to(PaperConfiguration::class.java)
        bind(MessageSnapshotProvider::class.java).to(PaperConfiguration::class.java)
        binder().bindLifecycle(StartupStage.LOAD, ConfigurationLifecycle::class.java)
    }

    @Provides
    fun provideConfigurationLifecycle(
        plugin: JavaPlugin,
        configuration: PaperConfiguration,
    ): ConfigurationLifecycle = ConfigurationLifecycle(plugin::saveDefaultConfig, configuration)

    @Provides
    @Singleton
    fun provideConfiguration(
        plugin: JavaPlugin,
        catalogs: MessageCatalogStore,
    ): PaperConfiguration = PaperConfiguration(plugin.dataFolder.toPath(), plugin.logger, catalogs)

    @Provides
    fun provideStartupCompletion(
        plugin: JavaPlugin,
        maintenance: LocaleMaintenance,
    ): StartupCompletion = LocaleStartupCompletion(maintenance, plugin.logger)

    @Provides
    @Singleton
    fun provideLocaleMaintenance(
        plugin: JavaPlugin,
        catalogs: MessageCatalogStore,
    ): LocaleMaintenance = LocaleMaintenance(plugin.dataFolder.toPath(), catalogs.reference(), plugin.logger)
}
