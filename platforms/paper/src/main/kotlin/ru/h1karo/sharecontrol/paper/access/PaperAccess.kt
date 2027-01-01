// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.access

import org.bukkit.command.BlockCommandSender
import org.bukkit.command.CommandSender
import org.bukkit.command.ConsoleCommandSender
import org.bukkit.command.ProxiedCommandSender
import org.bukkit.command.RemoteConsoleCommandSender
import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.command.DescriptorOperatorPermission
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.core.access.ActionAccessResult.Denied
import ru.h1karo.sharecontrol.core.access.ActionAccessResult.Denied.AccessDenialReason
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.access.ActionPermission.PermissionSender

/** Resolves feature-contributed action grants using Paper's sender permissions. */
class PaperAccess(
    private val permissionProvider: PermissionProvider,
    private val findAction: (String) -> ActionPermission?,
    grants: Set<DescriptorOperatorPermission> = emptySet(),
    private val reportProviderFailure: (String, RuntimeException) -> Unit,
) {
    constructor(
        permissionProvider: PermissionProvider,
        findAction: (String) -> ActionPermission?,
    ) : this(permissionProvider, findAction, emptySet(), { _, _ -> })

    private val descriptorNodes = grants.mapTo(mutableSetOf()) { it.node }
    private var providerFailureReported = false

    /** Checks a registered action and denies it when the permission provider fails. */
    fun check(
        sender: CommandSender,
        action: ActionPermission,
    ): ActionAccessResult =
        if (findAction(action.node) != action) {
            Denied(AccessDenialReason.ACTION_NOT_REGISTERED)
        } else {
            checkSender(sender, action)
        }

    /** Checks an active action or an explicit descriptor grant before command or join work. */
    fun checkCommandAndReport(
        sender: CommandSender,
        node: String,
    ): Boolean {
        val action = findAction(node)
        val result =
            when {
                action != null -> checkSender(sender, action)
                node in descriptorNodes -> resolvePermission(sender, node)
                else -> return false
            }
        reportFailure(node, result)
        return result == ActionAccessResult.Allowed
    }

    /** Resolves one gameplay action and reports provider failure before the caller rechecks player state. */
    fun checkAndReportFailure(
        sender: CommandSender,
        action: ActionPermission,
    ): ActionAccessResult {
        val result = check(sender, action)
        reportFailure(action.node, result)
        return result
    }

    /** Reports only the first provider failure of this enablement. Ordinary denials stay silent. */
    @Suppress("TooGenericExceptionCaught")
    private fun reportFailure(
        node: String,
        result: ActionAccessResult,
    ) {
        val failure = (result as? Denied)?.cause ?: return
        if (providerFailureReported) {
            return
        }

        providerFailureReported = true
        try {
            reportProviderFailure(node, failure)
        } catch (diagnostic: RuntimeException) {
            // A broken logging handler must not prevent the caller from denying the action.
            if (diagnostic !== failure) {
                failure.addSuppressed(diagnostic)
            }
        }
    }

    private fun checkSender(
        sender: CommandSender,
        action: ActionPermission,
    ): ActionAccessResult =
        if (sender.permissionSenderKind() !in action.allowedSenders) {
            Denied(AccessDenialReason.SENDER_NOT_ALLOWED)
        } else {
            resolvePermission(sender, action.node)
        }

    // A third-party provider can fail with any runtime exception. All such failures must deny access.
    @Suppress("TooGenericExceptionCaught")
    private fun resolvePermission(
        sender: CommandSender,
        node: String,
    ): ActionAccessResult =
        try {
            val granted = permissionProvider.hasPermission(sender, node)
            if (granted) ActionAccessResult.Allowed else Denied(AccessDenialReason.PERMISSION_NOT_GRANTED)
        } catch (failure: RuntimeException) {
            Denied(AccessDenialReason.PROVIDER_FAILURE, failure)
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
