// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.util.Locale

/** Renders feature-owned templates without interpreting argument values as formatting markup. */
class MessageService internal constructor(
    private val catalogStore: MessageCatalogStore,
    private val localeProvider: MessageLocaleProvider,
) {
    fun render(
        message: Message,
        recipientLocale: Locale,
    ): RenderedMessage = render(message, recipientLocale, localeProvider.serverLocale())

    fun render(
        message: Message,
        recipientLocale: Locale,
        serverLocale: Locale,
    ): RenderedMessage {
        val selected = catalogStore.template(message.domain, message.key, recipientLocale, serverLocale)
        val templateArguments = argumentNames(selected)
        require(templateArguments == message.arguments.keys) {
            "Message '${message.domain}.${message.key}' expects arguments ${templateArguments.sorted()}, " +
                "received ${message.arguments.keys.sorted()}"
        }
        val rendered = replaceArguments(selected, message)
        val text =
            if (message.channel == MessageChannel.CHAT && message.cause.hasPrefix) {
                "$SHARECONTROL_PREFIX $rendered"
            } else {
                rendered
            }

        return RenderedMessage(text, message.channel)
    }

    private fun replaceArguments(
        template: String,
        message: Message,
    ): String =
        ARGUMENT_PATTERN.replace(template) { match ->
            val name = match.groupValues[1]
            val value = message.arguments.getValue(name)
            when (message.channel) {
                MessageChannel.CHAT, MessageChannel.ACTION_BAR -> value.replace("\u00a7", "\\u00A7")
                MessageChannel.LOG -> value
            }
        }

    private val MessageCause.hasPrefix: Boolean
        get() = this == MessageCause.PERMISSION_DENIAL || this == MessageCause.STANDALONE_NOTICE

    private companion object {
        const val SHARECONTROL_PREFIX = "[ShareControl]"
    }
}

private val ARGUMENT_PATTERN = Regex("\\{([A-Za-z][A-Za-z0-9_]*)}")

internal fun argumentNames(text: String) = ARGUMENT_PATTERN.findAll(text).map { it.groupValues[1] }.toSet()
