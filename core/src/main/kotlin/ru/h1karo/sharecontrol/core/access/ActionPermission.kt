// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.access

/** A feature-owned action whose platform adapter resolves the permission grant. */
class ActionPermission(
    val node: String,
    val default: PermissionDefault,
    allowedSenders: Set<PermissionSender>,
) {
    val allowedSenders: Set<PermissionSender> = java.util.Set.copyOf(allowedSenders)

    init {
        require(node.matches(PERMISSION_NODE)) { "Invalid permission node '$node'" }
        require(allowedSenders.isNotEmpty()) { "An action must allow at least one sender kind" }
    }

    /** Identifies the kind of sender that may request a permission-protected action. */
    enum class PermissionSender {
        PLAYER,
        CONSOLE,
        COMMAND_BLOCK,
        REMOTE_CONSOLE,
        PROXIED,
        OTHER,
    }

    /** Describes the grant applied by the platform when no explicit permission is assigned. */
    enum class PermissionDefault {
        EVERYONE,
        NOBODY,
        OPERATORS,
        NON_OPERATORS,
    }

    private companion object {
        val PERMISSION_NODE = Regex("[a-z][a-z0-9_-]*(?:\\.[a-z][a-z0-9_-]*)+")
    }
}
