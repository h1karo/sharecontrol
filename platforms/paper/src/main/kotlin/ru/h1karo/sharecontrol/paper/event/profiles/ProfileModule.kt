// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import com.google.inject.AbstractModule
import com.google.inject.Inject
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import com.google.inject.multibindings.ProvidesIntoSet
import org.bukkit.event.HandlerList
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.PlayerProfiles
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfilePermissions
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.config.ConfigurationReloadListener
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.storage.profiles.PaperPlayerProfiles
import ru.h1karo.sharecontrol.runtime.LifecycleComponent
import ru.h1karo.sharecontrol.runtime.StartupStage
import ru.h1karo.sharecontrol.runtime.bindLifecycle

internal class ProfileModule : AbstractModule() {
    override fun configure() {
        bind(ProfileAccess::class.java).to(ProfileCoordinator::class.java)
        bind(PlayerProfiles::class.java).to(PaperPlayerProfiles::class.java).`in`(Singleton::class.java)

        val actions = Multibinder.newSetBinder(binder(), ActionPermission::class.java)
        for (mode in PlayerMode.entries) {
            actions.addBinding().toInstance(ProfilePermissions.forMode(mode))
        }

        Multibinder
            .newSetBinder(binder(), MessageDomain::class.java)
            .addBinding()
            .toInstance(ProfileMessages.domain)
        binder().bindLifecycle(StartupStage.ATTACH, ProfileLifecycle::class.java)
    }

    @ProvidesIntoSet
    fun recoverTemporaryItemsOnReload(
        plugin: JavaPlugin,
        temporaryItems: ProfileTemporaryItems,
    ): ConfigurationReloadListener =
        ConfigurationReloadListener {
            plugin.server.onlinePlayers.forEach(temporaryItems::schedule)
        }

    @Provides
    @Singleton
    fun provideCoordinator(
        records: PlayerProfiles,
        plugin: JavaPlugin,
    ): ProfileCoordinator = ProfileCoordinator(records, plugin.logger)

    @Provides
    @Singleton
    @Suppress("LongParameterList")
    fun provideModeListener(
        plugin: JavaPlugin,
        profiles: ProfileCoordinator,
        settings: PluginSettings,
        access: PaperAccess,
        messages: MessageService,
        temporaryItems: ProfileTemporaryItems,
        inventoryUses: ProfileInventoryUses,
    ): ProfileModeListener =
        ProfileModeListener(profiles, settings, access, messages, plugin.logger, inventoryUses) { player, complete ->
            plugin.server.scheduler.runTask(
                plugin,
                Runnable {
                    if (plugin.server.getPlayer(player.uniqueId) === player && !player.isDead) {
                        complete()
                        temporaryItems.schedule(player)
                    }
                },
            )
        }
}

internal class ProfileLifecycle
    @Inject
    @Suppress("LongParameterList")
    constructor(
        private val plugin: JavaPlugin,
        mode: ProfileModeListener,
        death: ProfileDeathListener,
        temporaryItems: ProfileTemporaryItems,
        items: ProfileItemGuard,
        world: ProfileWorldGuard,
        private val inventoryUses: ProfileInventoryUses,
    ) : LifecycleComponent {
        private val listeners = listOf(mode, death, temporaryItems, items, world, inventoryUses)

        @Suppress("TooGenericExceptionCaught")
        override fun start() {
            try {
                for (listener in listeners) {
                    plugin.server.pluginManager.registerEvents(listener, plugin)
                }
            } catch (failure: Throwable) {
                runCatching { stop() }.exceptionOrNull()?.let { cleanupFailure ->
                    if (cleanupFailure !== failure) {
                        failure.addSuppressed(cleanupFailure)
                    }
                }
                throw failure
            }
        }

        override fun stop() {
            listeners.forEach(HandlerList::unregisterAll)
            inventoryUses.clear()
        }
    }
