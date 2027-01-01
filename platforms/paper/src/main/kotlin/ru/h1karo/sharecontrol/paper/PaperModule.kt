// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import com.google.inject.AbstractModule
import com.google.inject.Provider
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.MapBinder
import com.google.inject.name.Named
import org.bukkit.Server
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.paper.command.PaperBranch
import ru.h1karo.sharecontrol.paper.command.registration.CommandAssemblyLifecycle
import ru.h1karo.sharecontrol.paper.command.registration.PaperCommandRegistrationLifecycle
import ru.h1karo.sharecontrol.paper.storage.saves.PlayerFiles
import ru.h1karo.sharecontrol.paper.updates.PaperBuildCompatibility
import ru.h1karo.sharecontrol.paper.updates.PaperUpdateEnvironment
import ru.h1karo.sharecontrol.paper.updates.PaperUpdatePlatform
import ru.h1karo.sharecontrol.runtime.StartupStage
import ru.h1karo.sharecontrol.runtime.bindLifecycle
import ru.h1karo.sharecontrol.updates.UpdateEnvironment
import ru.h1karo.sharecontrol.updates.UpdatePlatform
import ru.h1karo.sharecontrol.updates.release.PlatformVersionCompatibility
import java.util.logging.Logger

internal class PaperModule(
    private val plugin: Provider<JavaPlugin>,
) : AbstractModule() {
    override fun configure() {
        bind(JavaPlugin::class.java).toProvider(plugin)
        MapBinder.newMapBinder(binder(), String::class.java, PaperBranch::class.java)
        binder().bindLifecycle(StartupStage.ASSEMBLE, CommandAssemblyLifecycle::class.java)
        binder().bindLifecycle(StartupStage.EXPOSE, PaperCommandRegistrationLifecycle::class.java)
        bind(UpdatePlatform::class.java).to(PaperUpdatePlatform::class.java)
        bind(UpdateEnvironment::class.java)
            .to(PaperUpdateEnvironment::class.java)
            .`in`(Singleton::class.java)
        MapBinder
            .newMapBinder(binder(), String::class.java, PlatformVersionCompatibility::class.java)
            .addBinding("paper")
            .toInstance(PaperBuildCompatibility)
    }

    @Provides
    fun provideServer(plugin: JavaPlugin): Server = plugin.server

    @Provides
    @Singleton
    fun providePlayerFiles(server: Server): PlayerFiles = PlayerFiles { server.levelDirectory }

    @Provides
    @Named("sharecontrol.commands")
    fun provideCommandLogger(plugin: JavaPlugin): Logger = plugin.logger

    @Provides
    @Named("sharecontrol.updates")
    fun provideUpdatesLogger(plugin: JavaPlugin): Logger = plugin.logger
}
