// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.access

import org.bukkit.command.BlockCommandSender
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.ProxiedCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.core.access.AccessDenialReason
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.access.ActionAccessResult.Denied
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.PermissionSender

/** Resolves feature-contributed action grants using Paper's sender permissions. */
class PaperAccess(
    private val permissionProvider: PermissionProvider,
    private val permissionRegistrar: PermissionRegistrar,
) : AutoCloseable {
    private val registeredActions = mutableMapOf<String, ActionPermission>()

    /** Registers an action once during plugin setup. Duplicate permission nodes are rejected. */
    fun register(action: ActionPermission) {
        require(action.node !in registeredActions) {
            "Permission action '${action.node}' is already registered"
        }

        permissionRegistrar.register(action)
        registeredActions[action.node] = action
    }

    /** Releases only the registration owned by this feature. */
    fun unregister(action: ActionPermission) {
        if (registeredActions[action.node] === action) {
            permissionRegistrar.unregister(action.node)
            registeredActions.remove(action.node)
        }
    }

    /** Checks a registered action and denies it when the permission provider fails. */
    fun check(
        sender: CommandSender,
        action: ActionPermission,
    ): ActionAccessResult =
        when {
            registeredActions[action.node] != action -> Denied(AccessDenialReason.ACTION_NOT_REGISTERED)
            sender.permissionSenderKind() !in action.allowedSenders -> Denied(AccessDenialReason.SENDER_NOT_ALLOWED)
            else -> resolvePermission(sender, action.node)
        }

    /** Resolves a command permission, including nodes declared only in the plugin descriptor. */
    fun hasCommandPermission(
        sender: CommandSender,
        node: String,
    ): Boolean {
        val action = registeredActions[node]
        val result = if (action == null) resolvePermission(sender, node) else check(sender, action)
        return result == ActionAccessResult.Allowed
    }

    /** Removes permissions created by this service and clears its feature registrations. */
    override fun close() {
        registeredActions.keys.forEach(permissionRegistrar::unregister)
        registeredActions.clear()
    }

    private fun resolvePermission(
        sender: CommandSender,
        node: String,
    ): ActionAccessResult =
        try {
            if (permissionProvider.hasPermission(sender, node)) {
                ActionAccessResult.Allowed
            } else {
                Denied(AccessDenialReason.PERMISSION_NOT_GRANTED)
            }
        } catch (_: RuntimeException) {
            Denied(AccessDenialReason.PROVIDER_FAILURE)
        }

    private fun CommandSender.permissionSenderKind(): PermissionSender =
        when (this) {
            is Player -> PermissionSender.PLAYER
            is BlockCommandSender -> PermissionSender.COMMAND_BLOCK
            is RemoteConsoleCommandSender -> PermissionSender.REMOTE_CONSOLE
            is ConsoleCommandSender -> PermissionSender.CONSOLE
            is ProxiedCommandSender -> PermissionSender.PROXIED
            else -> PermissionSender.OTHER
        }
}
