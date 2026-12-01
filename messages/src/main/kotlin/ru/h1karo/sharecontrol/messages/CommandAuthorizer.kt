// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import ru.h1karo.sharecontrol.command.CommandContext

/** Checks a command permission before invoking the operation that may read targets or state. */
class CommandAuthorizer internal constructor(
    private val messages: MessageService,
) {
    fun <T> authorize(
        context: CommandContext,
        permission: String,
        denial: Message,
        operation: () -> T,
    ): AuthorizationResult<T> {
        if (!context.hasPermission(permission)) {
            val denialText =
                messages
                    .render(
                        denial.copy(cause = MessageCause.PERMISSION_DENIAL, channel = MessageChannel.CHAT),
                        context.locale,
                    ).text
            context.reply(denialText)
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
