// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.core.access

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

    private companion object {
        val PERMISSION_NODE = Regex("[a-z][a-z0-9_-]*(?:\\.[a-z][a-z0-9_-]*)+")
    }
}

enum class AccessDenialReason {
    ACTION_NOT_REGISTERED,
    SENDER_NOT_ALLOWED,
    PERMISSION_NOT_GRANTED,
    PROVIDER_FAILURE,
}

sealed interface ActionAccessResult {
    data object Allowed : ActionAccessResult

    data class Denied(
        val reason: AccessDenialReason,
    ) : ActionAccessResult
}
