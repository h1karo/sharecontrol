// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.access

import com.google.inject.AbstractModule
import com.google.inject.Provider
import com.google.inject.Provides
import com.google.inject.Singleton
import com.google.inject.multibindings.Multibinder
import org.bukkit.Server
import org.bukkit.permissions.PermissionDefault
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.command.DescriptorOperatorPermission
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.runtime.StartupStage
import ru.h1karo.sharecontrol.runtime.bindLifecycle

internal class AccessModule : AbstractModule() {
    override fun configure() {
        Multibinder.newSetBinder(binder(), ActionPermission::class.java)
        Multibinder.newSetBinder(binder(), DescriptorOperatorPermission::class.java)
        binder().bindLifecycle(StartupStage.REGISTER, PermissionLifecycle::class.java)
    }

    @Provides
    fun provideRegistrar(server: Server): PermissionRegistrar = BukkitPermissionRegistrar(server.pluginManager)

    @Provides
    @Singleton
    fun providePaperAccess(
        plugin: JavaPlugin,
        permissions: Provider<PermissionLifecycle>,
        grants: Set<@JvmSuppressWildcards DescriptorOperatorPermission>,
    ): PaperAccess {
        val declared = plugin.pluginMeta.permissions.associateBy { it.name }
        for (grant in grants) {
            require(declared[grant.node]?.default == PermissionDefault.OP) {
                "Expected operator permission '${grant.node}' in plugin.yml"
            }
        }

        return PaperAccess(
            PermissionProvider { sender, node -> sender.hasPermission(node) },
            { node -> permissions.get().findAction(node) },
            grants,
        ) { node, failure ->
            // Provider messages may include player data. Report only the operation and exception type.
            val type = failure.javaClass.name
            plugin.logger.warning("Permission provider failed for $node ($type). Access denied.")
        }
    }
}
