// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.updates

import ru.h1karo.sharecontrol.command.CommandContext
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import java.util.Locale
import java.util.concurrent.CountDownLatch

internal class RecordingCommandContext(
    private val messages: MessageService,
    private val locale: Locale = Locale.ENGLISH,
    private val permitted: Boolean = true,
) : CommandContext {
    val replies = mutableListOf<String>()
    val replyLatch = CountDownLatch(1)
    val checkedPermissions = mutableListOf<String>()

    override fun checkPermissionAndReportFailure(permission: String): Boolean {
        checkedPermissions += permission
        return permitted
    }

    override fun reply(message: Message) {
        replies += messages.resolve(message, locale).plainText()
        replyLatch.countDown()
    }
}
