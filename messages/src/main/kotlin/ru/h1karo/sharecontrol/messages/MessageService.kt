// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.util.Locale

/** Renders feature-owned templates with legacy colors while keeping argument values literal. */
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
        val rendered = renderTemplate(selected, message)
        val text =
            if (message.channel == MessageChannel.CHAT && message.cause.hasPrefix) {
                "$SHARECONTROL_PREFIX $rendered"
            } else {
                rendered
            }

        return RenderedMessage(text, message.channel)
    }

    private fun renderTemplate(
        template: String,
        message: Message,
    ): String =
        MESSAGE_TOKEN_PATTERN.replace(template) { match ->
            val name = match.groupValues[1]
            when {
                name.isNotEmpty() -> {
                    val value = message.arguments.getValue(name)
                    if (message.channel == MessageChannel.LOG) {
                        value
                    } else {
                        value.replace(SECTION_SIGN, VISIBLE_SECTION_SIGN)
                    }
                }

                match.value.length == 2 -> {
                    if (message.channel == MessageChannel.LOG) {
                        ""
                    } else {
                        SECTION_SIGN + match.value[1].lowercaseChar()
                    }
                }

                message.channel == MessageChannel.LOG -> {
                    match.value
                }

                else -> {
                    VISIBLE_SECTION_SIGN
                }
            }
        }

    private val MessageCause.hasPrefix: Boolean
        get() = this == MessageCause.PERMISSION_DENIAL || this == MessageCause.STANDALONE_NOTICE

    private companion object {
        const val SECTION_SIGN = "\u00a7"
        const val VISIBLE_SECTION_SIGN = "\\u00A7"
        const val SHARECONTROL_PREFIX = "[ShareControl]"
    }
}

private val ARGUMENT_PATTERN = Regex("\\{([A-Za-z][A-Za-z0-9_]*)}")
private val LEGACY_CODE_PATTERN = Regex("[&§][0-9a-fk-orA-FK-OR]")
private val MESSAGE_TOKEN_PATTERN = Regex(ARGUMENT_PATTERN.pattern + "|" + LEGACY_CODE_PATTERN.pattern + "|§")

internal fun hasTemplateContent(template: String): Boolean = LEGACY_CODE_PATTERN.replace(template, "").isNotBlank()

internal fun argumentNames(text: String) = ARGUMENT_PATTERN.findAll(text).map { it.groupValues[1] }.toSet()
