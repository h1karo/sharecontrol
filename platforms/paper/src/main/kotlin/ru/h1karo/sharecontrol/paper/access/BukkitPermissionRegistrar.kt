// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.access

import org.bukkit.permissions.Permission
import org.bukkit.plugin.PluginManager
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionDefault
import ru.h1karo.sharecontrol.paper.lifecycle.Cleanup
import org.bukkit.permissions.PermissionDefault as BukkitPermissionDefault

/** Adds missing Bukkit permissions and leaves descriptor-owned registrations in place. */
internal class BukkitPermissionRegistrar(
    private val pluginManager: PluginManager,
    private val revokeDefault: (Permission) -> Unit = { it.default = BukkitPermissionDefault.FALSE },
) : PermissionRegistrar {
    @Suppress("TooGenericExceptionCaught")
    override fun register(action: ActionPermission): AutoCloseable {
        val expectedDefault = action.default.toBukkitDefault()
        val existing = pluginManager.getPermission(action.node)
        if (existing != null) {
            require(existing.default == expectedDefault) {
                "Permission '${action.node}' has default ${existing.default}, but its action declares $expectedDefault"
            }

            return AutoCloseable {}
        }

        val permission = Permission(action.node, expectedDefault)
        try {
            pluginManager.addPermission(permission)
        } catch (failure: Throwable) {
            // Paper can fail in a subscriber after publishing the node.
            release(permission, Cleanup(failure))
        }

        return AutoCloseable { release(permission, Cleanup()) }
    }

    private fun release(
        permission: Permission,
        cleanup: Cleanup,
    ) {
        var owned = permission
        cleanup.attempt {
            // Paper tracks grants by object but recalculates them only while the name is present.
            // If another plugin removed just the name, temporarily supply a node with no grants.
            if (pluginManager.getPermission(permission.name) == null) {
                if (!hasDefaultGrant(permission)) {
                    return@attempt
                }

                owned = Permission(permission.name, BukkitPermissionDefault.FALSE)
                pluginManager.addPermission(owned)
            }

            if (permission.default != BukkitPermissionDefault.FALSE || hasDefaultGrant(permission)) {
                revokeDefault(permission)
            }
        }
        cleanup.attempt {
            if (owns(owned)) {
                pluginManager.removePermission(owned.name)
            }
        }
        cleanup.finish()
    }

    private fun hasDefaultGrant(node: Permission): Boolean =
        node in pluginManager.getDefaultPermissions(true) || node in pluginManager.getDefaultPermissions(false)

    private fun owns(permission: Permission): Boolean = pluginManager.getPermission(permission.name) === permission

    private fun PermissionDefault.toBukkitDefault(): BukkitPermissionDefault =
        when (this) {
            PermissionDefault.EVERYONE -> BukkitPermissionDefault.TRUE
            PermissionDefault.NOBODY -> BukkitPermissionDefault.FALSE
            PermissionDefault.OPERATORS -> BukkitPermissionDefault.OP
            PermissionDefault.NON_OPERATORS -> BukkitPermissionDefault.NOT_OP
        }
}
