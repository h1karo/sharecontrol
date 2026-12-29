// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.command

import ru.h1karo.sharecontrol.messages.Message

/** Checks a command permission before invoking the operation that may read targets or state. */
class CommandAuthorizer {
    fun <T> authorize(
        context: CommandContext,
        permission: String,
        denial: Message,
        operation: () -> T,
    ): Result<T> {
        val granted = context.checkPermissionAndReportFailure(permission)
        if (!granted) {
            context.reply(denial.copy(cause = Message.Cause.PERMISSION_DENIAL, channel = Message.Channel.CHAT))
            return Result.Denied
        }

        return Result.Allowed(operation())
    }

    sealed interface Result<out T> {
        data class Allowed<T>(
            val value: T,
        ) : Result<T>

        data object Denied : Result<Nothing>
    }
}
