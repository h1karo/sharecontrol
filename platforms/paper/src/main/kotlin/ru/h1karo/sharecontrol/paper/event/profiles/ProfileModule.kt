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
import ru.h1karo.sharecontrol.paper.event.profiles.admission.AdmissionContinuations
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ModeRequests
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ProfileAdmission
import ru.h1karo.sharecontrol.paper.event.profiles.admission.ProfileMessages
import ru.h1karo.sharecontrol.paper.event.profiles.temporary.ProfileTemporaryItems
import ru.h1karo.sharecontrol.paper.event.profiles.temporary.TemporaryItemListener
import ru.h1karo.sharecontrol.paper.event.profiles.temporary.TemporaryItemRecovery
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
    fun provideStore(plugin: JavaPlugin): TemporaryItemStore = TemporaryItemStore.create(logger = { plugin.logger })

    @Provides
    @Singleton
    fun provideRecovery(
        profiles: ProfileAccess,
        actions: ProfileActionGuard,
        plugin: JavaPlugin,
        store: TemporaryItemStore,
    ): TemporaryItemRecovery = TemporaryItemRecovery(profiles, actions, plugin, store)

    @Provides
    @Singleton
    fun provideTemporaryItems(
        plugin: JavaPlugin,
        store: TemporaryItemStore,
        recovery: TemporaryItemRecovery,
    ): ProfileTemporaryItems = ProfileTemporaryItems(plugin, store, recovery)

    @Provides
    fun provideTemporaryListener(
        profiles: ProfileAccess,
        actions: ProfileActionGuard,
        plugin: JavaPlugin,
        items: ProfileTemporaryItems,
        recovery: TemporaryItemRecovery,
    ): TemporaryItemListener = TemporaryItemListener(profiles, actions, plugin, items, recovery)

    @ProvidesIntoSet
    fun recoverTemporaryItemsOnReload(
        plugin: JavaPlugin,
        recovery: TemporaryItemRecovery,
    ): ConfigurationReloadListener =
        ConfigurationReloadListener {
            plugin.server.onlinePlayers.forEach(recovery::schedule)
        }

    @Provides
    @Singleton
    fun provideCoordinator(
        records: PlayerProfiles,
        plugin: JavaPlugin,
    ): ProfileCoordinator = ProfileCoordinator(records, plugin.logger)

    @Provides
    @Singleton
    fun provideModeRequests(
        profiles: ProfileCoordinator,
        settings: PluginSettings,
        access: PaperAccess,
        inventoryUses: ProfileInventoryUses,
    ): ModeRequests = ModeRequests(profiles, settings, access, inventoryUses)

    @Provides
    @Singleton
    @Suppress("LongParameterList")
    fun provideAdmission(
        plugin: JavaPlugin,
        profiles: ProfileCoordinator,
        settings: PluginSettings,
        access: PaperAccess,
        messages: MessageService,
        ticks: AdmissionContinuations,
        inventoryUses: ProfileInventoryUses,
        requests: ModeRequests,
    ): ProfileAdmission =
        ProfileAdmission(
            profiles = profiles,
            settings = settings,
            access = access,
            messages = messages,
            logger = plugin.logger,
            inventoryUses = inventoryUses,
            continuations = ticks,
            requests = requests,
        )

    @Provides
    @Singleton
    fun provideContinuations(
        plugin: JavaPlugin,
        profiles: ProfileCoordinator,
        recovery: TemporaryItemRecovery,
    ): AdmissionContinuations =
        AdmissionContinuations(
            profiles,
            nextTick = { task -> plugin.server.scheduler.runTask(plugin, Runnable(task)) },
            registered = { plugin.server.getPlayer(it) },
            enabled = { plugin.isEnabled },
            scheduleRecovery = recovery::schedule,
        )
}
