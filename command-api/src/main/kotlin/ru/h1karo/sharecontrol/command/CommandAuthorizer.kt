// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.command

import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageCause
import ru.h1karo.sharecontrol.messages.MessageChannel

/** Checks a command permission before invoking the operation that may read targets or state. */
class CommandAuthorizer {
    fun <T> authorize(
        context: CommandContext,
        permission: String,
        denial: Message,
        operation: () -> T,
    ): AuthorizationResult<T> {
        if (!context.hasPermission(permission)) {
            context.reply(denial.copy(cause = MessageCause.PERMISSION_DENIAL, channel = MessageChannel.CHAT))
            return AuthorizationResult.Denied
        }

        return AuthorizationResult.Allowed(operation())
    }
}

sealed interface AuthorizationResult<out T> {
    data class Allowed<T>(
        val value: T,
    ) : AuthorizationResult<T>

    data object Denied : AuthorizationResult<Nothing>
}
