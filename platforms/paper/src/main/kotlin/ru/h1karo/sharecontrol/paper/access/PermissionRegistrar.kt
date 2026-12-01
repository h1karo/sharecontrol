// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.access

import org.bukkit.permissions.Permission
import org.bukkit.plugin.PluginManager
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.PermissionDefault
import org.bukkit.permissions.PermissionDefault as BukkitPermissionDefault

/** Registers an action's default grant with the platform permission system. */
interface PermissionRegistrar {
    fun register(action: ActionPermission)

    fun unregister(permissionNode: String)
}

/** Adds missing Bukkit permissions and leaves descriptor-owned registrations in place. */
class BukkitPermissionRegistrar(
    private val pluginManager: PluginManager,
) : PermissionRegistrar {
    private val permissionsAddedHere = mutableSetOf<String>()

    override fun register(action: ActionPermission) {
        val expectedDefault = action.default.toBukkitDefault()
        val existingPermission = pluginManager.getPermission(action.node)
        if (existingPermission == null) {
            pluginManager.addPermission(Permission(action.node, expectedDefault))
            permissionsAddedHere += action.node
        } else {
            require(existingPermission.default == expectedDefault) {
                "Permission '${action.node}' has default ${existingPermission.default}, " +
                    "but its action declares $expectedDefault"
            }
        }
    }

    override fun unregister(permissionNode: String) {
        if (permissionsAddedHere.remove(permissionNode)) {
            pluginManager.removePermission(permissionNode)
        }
    }

    private fun PermissionDefault.toBukkitDefault(): BukkitPermissionDefault =
        when (this) {
            PermissionDefault.EVERYONE -> BukkitPermissionDefault.TRUE
            PermissionDefault.NOBODY -> BukkitPermissionDefault.FALSE
            PermissionDefault.OPERATORS -> BukkitPermissionDefault.OP
            PermissionDefault.NON_OPERATORS -> BukkitPermissionDefault.NOT_OP
        }
}
