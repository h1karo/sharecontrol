// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.util.Locale

/** Selects a template from the active snapshot without interpreting argument values. */
class MessageService internal constructor(
    private val snapshots: MessageSnapshotProvider,
) {
    /**
     * Uses the console locale for logs and a null recipient.
     * @throws IllegalStateException for an unknown message key
     * @throws IllegalArgumentException if the named arguments differ from the selected template
     */
    fun resolve(
        message: Message,
        recipientLocale: Locale?,
    ): ResolvedMessage {
        val locale = if (message.channel == Message.Channel.LOG) null else recipientLocale
        val selected = snapshots.snapshot().template(message, locale)
        val templateArguments = argumentNames(selected)
        require(templateArguments == message.arguments.keys) {
            "Message '${message.domain}.${message.key}' expects arguments ${templateArguments.sorted()}, " +
                "received ${message.arguments.keys.sorted()}"
        }

        val prefixed = message.channel == Message.Channel.CHAT && message.cause.hasPrefix
        return ResolvedMessage(selected, message, prefixed)
    }

    private val Message.Cause.hasPrefix: Boolean
        get() = this == Message.Cause.PERMISSION_DENIAL || this == Message.Cause.STANDALONE_NOTICE
}
