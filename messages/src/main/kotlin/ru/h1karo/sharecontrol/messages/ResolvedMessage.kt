// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

class ResolvedMessage(
    val template: String,
    message: Message,
    prefixed: Boolean,
) {
    val arguments: Map<String, String> = message.arguments
    val channel: Message.Channel = message.channel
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
