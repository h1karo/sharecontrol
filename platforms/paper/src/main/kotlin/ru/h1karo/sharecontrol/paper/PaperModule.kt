// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper

import com.google.inject.AbstractModule
import com.google.inject.Inject
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.MapBinder
import com.google.inject.name.Names
import io.papermc.paper.ServerBuildInfo
import org.bukkit.Server
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.messages.MessageLocaleProvider
import ru.h1karo.sharecontrol.paper.command.CommandAssemblyLifecycle
import ru.h1karo.sharecontrol.paper.command.PaperCommandRegistrationLifecycle
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.runtime.StartupStage
import ru.h1karo.sharecontrol.runtime.bindLifecycle
import ru.h1karo.sharecontrol.updates.PlatformVersion
import ru.h1karo.sharecontrol.updates.PlatformVersionCompatibility
import ru.h1karo.sharecontrol.updates.SelectionInput
import ru.h1karo.sharecontrol.updates.UpdateEnvironment
import java.util.NoSuchElementException
import java.util.logging.Logger

internal class PaperModule(
    private val plugin: JavaPlugin,
) : AbstractModule() {
    override fun configure() {
        bind(JavaPlugin::class.java).toInstance(plugin)
        bind(Server::class.java).toInstance(plugin.server)
        binder().bindLifecycle(StartupStage.ASSEMBLE, CommandAssemblyLifecycle::class.java)
        binder().bindLifecycle(StartupStage.EXPOSE, PaperCommandRegistrationLifecycle::class.java)
        bind(UpdateEnvironment::class.java)
            .to(PaperUpdateEnvironment::class.java)
            .`in`(Singleton::class.java)
        MapBinder
            .newMapBinder(binder(), String::class.java, PlatformVersionCompatibility::class.java)
            .addBinding("paper")
            .toInstance(PaperBuildCompatibility)
        bind(Logger::class.java)
            .annotatedWith(Names.named("sharecontrol.updates"))
            .toInstance(plugin.logger)
    }

    @Provides
    @Singleton
    fun provideMessageLocaleProvider(settings: PluginSettings): MessageLocaleProvider =
        MessageLocaleProvider { settings.current.serverLocale }
}

internal class PaperUpdateEnvironment
    @Inject
    constructor(
        private val plugin: JavaPlugin,
    ) : UpdateEnvironment {
        override fun selectionInput(): SelectionInput? {
            val serverBuildInfo =
                try {
                    ServerBuildInfo.buildInfo()
                } catch (_: NoSuchElementException) {
                    return null
                }

            return selectionInputFor(
                serverBuildInfo = serverBuildInfo,
                installedVersion = plugin.pluginMeta.version,
                javaFeature = Runtime.version().feature(),
            )
        }
    }

internal fun selectionInputFor(
    serverBuildInfo: ServerBuildInfo?,
    installedVersion: String,
    javaFeature: Int,
): SelectionInput? {
    if (serverBuildInfo == null || serverBuildInfo.brandId() != ServerBuildInfo.BRAND_PAPER_ID) {
        return null
    }

    val paperBuild = serverBuildInfo.buildNumber().orElse(0)
    val minecraftVersion = serverBuildInfo.minecraftVersionId()
    val hasVersions = minecraftVersion.isNotBlank() && installedVersion.isNotBlank()
    return if (hasVersions && paperBuild > 0 && javaFeature > 0) {
        SelectionInput(
            platform = PlatformVersion(type = "paper", version = paperBuild.toString()),
            minecraftVersion = minecraftVersion,
            javaFeature = javaFeature,
            channel = "stable",
            installedVersion = installedVersion,
        )
    } else {
        null
    }
}
