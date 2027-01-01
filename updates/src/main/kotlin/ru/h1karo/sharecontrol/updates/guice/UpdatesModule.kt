// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates.guice

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.MapBinder
import com.google.inject.multibindings.Multibinder
import com.google.inject.name.Named
import ru.h1karo.sharecontrol.command.CommandBranch
import ru.h1karo.sharecontrol.command.DescriptorOperatorPermission
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.runtime.StartupStage
import ru.h1karo.sharecontrol.runtime.bindLifecycle
import ru.h1karo.sharecontrol.updates.UpdateCheckService
import ru.h1karo.sharecontrol.updates.UpdateMessages
import ru.h1karo.sharecontrol.updates.UpdatePermissions
import ru.h1karo.sharecontrol.updates.UpdatePlatform
import ru.h1karo.sharecontrol.updates.command.UpdateCheckCommand
import ru.h1karo.sharecontrol.updates.github.GitHubReleaseClient
import ru.h1karo.sharecontrol.updates.lifecycle.UpdatesLifecycle
import ru.h1karo.sharecontrol.updates.release.PlatformVersionCompatibility
import java.util.logging.Logger
import kotlin.jvm.JvmSuppressWildcards

/** Contributes the update command, messages, startup check, and shared version service. */
class UpdatesModule : AbstractModule() {
    override fun configure() {
        MapBinder.newMapBinder(binder(), String::class.java, PlatformVersionCompatibility::class.java)

        MapBinder
            .newMapBinder(binder(), String::class.java, CommandBranch::class.java)
            .addBinding("update")
            .to(UpdateCheckCommand::class.java)

        Multibinder
            .newSetBinder(binder(), MessageDomain::class.java)
            .addBinding()
            .toInstance(UpdateMessages.domain)

        val permissions = Multibinder.newSetBinder(binder(), DescriptorOperatorPermission::class.java)
        for (permission in UpdatePermissions.descriptorPermissions) {
            permissions.addBinding().toInstance(permission)
        }

        binder().bindLifecycle(StartupStage.ATTACH, UpdatesLifecycle::class.java)
    }

    @Provides
    @Singleton
    fun provideGitHubReleaseClient(
        platformVersionCompatibility: Map<String, @JvmSuppressWildcards PlatformVersionCompatibility>,
    ): GitHubReleaseClient = GitHubReleaseClient(platformVersionCompatibility)

    @Provides
    @Singleton
    internal fun checkService(
        client: GitHubReleaseClient,
        platform: UpdatePlatform,
        @Named("sharecontrol.updates") logger: Logger,
    ): UpdateCheckService = UpdateCheckService(logger, delivery = platform::enqueueDelivery, lookup = client::check)
}
