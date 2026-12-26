// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.util.Locale

/** Selects a template from the active snapshot without interpreting argument values. */
class MessageService internal constructor(
    private val snapshots: MessageSnapshotProvider,
) {
    fun resolve(
        message: Message,
        recipientLocale: Locale?,
    ): ResolvedMessage {
        val locale = if (message.channel == MessageChannel.LOG) null else recipientLocale
        val selected = snapshots.snapshot().template(message, locale)
        val templateArguments = argumentNames(selected)
        require(templateArguments == message.arguments.keys) {
            "Message '${message.domain}.${message.key}' expects arguments ${templateArguments.sorted()}, " +
                "received ${message.arguments.keys.sorted()}"
        }

        val prefixed = message.channel == MessageChannel.CHAT && message.cause.hasPrefix
        return ResolvedMessage(selected, message.arguments, message.channel, prefixed)
    }

    private val MessageCause.hasPrefix: Boolean
        get() = this == MessageCause.PERMISSION_DENIAL || this == MessageCause.STANDALONE_NOTICE
}

class ResolvedMessage(
    val template: String,
    val arguments: Map<String, String>,
    val channel: MessageChannel,
    prefixed: Boolean,
) {
    val prefix: String = if (prefixed) "[ShareControl] " else ""

    /** Strip only catalog codes, without rescanning substituted text or joining tokens across a removed code. */
    fun plainText(): String =
        prefix +
            MESSAGE_TOKEN_PATTERN.replace(template) { match ->
                val name = match.groupValues[1]
                when {
                    name.isNotEmpty() -> arguments.getValue(name)
                    match.value.length == 2 -> ""
                    else -> match.value
                }
            }
}

val ARGUMENT_PATTERN = Regex("\\{([A-Za-z][A-Za-z0-9_]*)}")
private val LEGACY_CODE_PATTERN = Regex("[&§][0-9a-fk-orA-FK-OR]")
val MESSAGE_TOKEN_PATTERN = Regex(ARGUMENT_PATTERN.pattern + "|" + LEGACY_CODE_PATTERN.pattern + "|§")

internal fun hasTemplateContent(template: String): Boolean = LEGACY_CODE_PATTERN.replace(template, "").isNotBlank()

internal fun argumentNames(text: String) = ARGUMENT_PATTERN.findAll(text).map { it.groupValues[1] }.toSet()
