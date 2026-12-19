// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.worldpolicy

import com.google.inject.AbstractModule
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import org.bukkit.Server
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.messages.MessageDomain
import ru.h1karo.sharecontrol.paper.access.BukkitPermissionRegistrar
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.access.PermissionProvider
import ru.h1karo.sharecontrol.runtime.StartupStage
import ru.h1karo.sharecontrol.runtime.bindLifecycle

internal class WorldPolicyModule : AbstractModule() {
    override fun configure() {
        Multibinder.newSetBinder(binder(), ActionPermission::class.java)
        Multibinder
            .newSetBinder(binder(), MessageDomain::class.java)
            .addBinding()
            .toInstance(RulesMessages.domain)

        binder().bindLifecycle(StartupStage.ATTACH, WorldPolicyLifecycle::class.java)
    }

    @Provides
    @Singleton
    fun providePaperAccess(server: Server): PaperAccess =
        PaperAccess(
            PermissionProvider { sender, node -> sender.hasPermission(node) },
            BukkitPermissionRegistrar(server.pluginManager),
        )
}
