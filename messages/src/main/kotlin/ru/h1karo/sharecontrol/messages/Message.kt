// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

/** A feature-owned message key and literal, named arguments for its localized template. */
data class Message(
    val domain: String,
    val key: String,
    val arguments: Map<String, String> = emptyMap(),
    val cause: MessageCause = MessageCause.COMMAND_REPLY,
    val channel: MessageChannel = MessageChannel.CHAT,
)

enum class MessageCause {
    COMMAND_REPLY,
    PERMISSION_DENIAL,
    STANDALONE_NOTICE,
}

enum class MessageChannel {
    CHAT,
    ACTION_BAR,
    LOG,
}

data class RenderedMessage(
    val text: String,
    val channel: MessageChannel,
)
