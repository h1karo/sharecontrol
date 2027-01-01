// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.event.profiles

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import com.google.inject.multibindings.ProvidesIntoSet
import org.bukkit.Server
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.context.PlayerMode
import ru.h1karo.sharecontrol.core.profiles.PlayerProfiles
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.core.profiles.ProfilePermissions
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.config.runtime.ConfigurationReloadListener
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ProfileAdmission
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ProfileMessages
import ru.h1karo.sharecontrol.paper.event.profiles.temporary.ProfileTemporaryItems
import ru.h1karo.sharecontrol.paper.event.profiles.transition.ProfileCoordinator
import ru.h1karo.sharecontrol.paper.storage.profiles.PaperPlayerProfiles
import ru.h1karo.sharecontrol.paper.storage.profiles.TemporaryItemStore
import ru.h1karo.sharecontrol.paper.storage.saves.PlayerFiles
import ru.h1karo.sharecontrol.runtime.StartupStage
import ru.h1karo.sharecontrol.runtime.bindLifecycle

internal class ProfileModule : AbstractModule() {
    override fun configure() {
        bind(ProfileAccess::class.java).to(ProfileCoordinator::class.java)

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

    @Provides
    @Singleton
    fun provideRecords(
        plugin: JavaPlugin,
        server: Server,
        files: PlayerFiles,
    ): PlayerProfiles = PaperPlayerProfiles.create(plugin, server, files)

    @Provides
    @Singleton
    fun provideTemporaryItems(
        profiles: ProfileAccess,
        actions: ProfileActionGuard,
        plugin: JavaPlugin,
    ): ProfileTemporaryItems {
        val store = TemporaryItemStore.create(logger = { plugin.logger })
        return ProfileTemporaryItems(profiles, actions, plugin, store)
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
    fun provideAdmission(
        plugin: JavaPlugin,
        profiles: ProfileCoordinator,
        settings: PluginSettings,
        access: PaperAccess,
        messages: MessageService,
        temporaryItems: ProfileTemporaryItems,
        inventoryUses: ProfileInventoryUses,
    ): ProfileAdmission =
        ProfileAdmission(profiles, settings, access, messages, plugin.logger, inventoryUses) { player, complete ->
            plugin.server.scheduler.runTask(
                plugin,
                Runnable {
                    val current = plugin.server.getPlayer(player.uniqueId) === player && !player.isDead
                    if (current && plugin.isEnabled && profiles.ownsSession(player)) {
                        complete()
                        temporaryItems.schedule(player)
                    }
                },
            )
        }
}
