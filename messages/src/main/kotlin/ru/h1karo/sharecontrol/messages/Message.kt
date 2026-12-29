// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.messages

import java.util.Collections
import java.util.Objects

/** A feature-owned message key and a snapshot of literal, named arguments for its localized template. */
class Message(
    val domain: String,
    val key: String,
    arguments: Map<String, String> = emptyMap(),
    val cause: Cause = Cause.COMMAND_REPLY,
    val channel: Channel = Channel.CHAT,
) {
    val arguments: Map<String, String> = Collections.unmodifiableMap(LinkedHashMap(arguments))

    fun copy(
        domain: String = this.domain,
        key: String = this.key,
        arguments: Map<String, String> = this.arguments,
        cause: Cause = this.cause,
        channel: Channel = this.channel,
    ): Message = Message(domain, key, arguments, cause, channel)

    override fun equals(other: Any?): Boolean {
        if (other !is Message || domain != other.domain || key != other.key) {
            return false
        }

        return arguments == other.arguments && cause == other.cause && channel == other.channel
    }

    override fun hashCode(): Int = Objects.hash(domain, key, arguments, cause, channel)

    override fun toString(): String {
        val content = "domain=$domain, key=$key, arguments=$arguments"
        return "Message($content, cause=$cause, channel=$channel)"
    }

    enum class Cause {
        COMMAND_REPLY,
        PERMISSION_DENIAL,
        STANDALONE_NOTICE,
    }

    enum class Channel {
        CHAT,
        ACTION_BAR,
        LOG,
    }
}
