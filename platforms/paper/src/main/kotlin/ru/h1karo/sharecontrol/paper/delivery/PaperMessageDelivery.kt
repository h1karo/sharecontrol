// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.delivery

import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.messages.ARGUMENT_PATTERN
import ru.h1karo.sharecontrol.messages.MESSAGE_TOKEN_PATTERN
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageChannel
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.ResolvedMessage
import ru.h1karo.sharecontrol.messages.parseLocaleTag
import java.util.Locale
import java.util.logging.Logger

/** Converts template formatting to native Adventure styles for Paper audiences. */
internal fun deliverMessage(
    message: ResolvedMessage,
    recipient: Audience,
    logger: Logger,
) {
    when (message.channel) {
        MessageChannel.CHAT -> recipient.sendMessage(message.component())
        MessageChannel.ACTION_BAR -> recipient.sendActionBar(message.component())
        MessageChannel.LOG -> logger.info(message.plainText())
    }
}

internal fun ResolvedMessage.component(): Component {
    val normalized =
        MESSAGE_TOKEN_PATTERN.replace(template) { token ->
            when {
                token.value == "§" -> VISIBLE_SECTION_SIGN
                token.value.length == 2 -> "§" + token.value[1].lowercaseChar()
                else -> token.value
            }
        }
    val styled = serializer.deserialize(prefix + normalized)
    return styled.replaceText { config ->
        config.match(ARGUMENT_PATTERN.toPattern()).replacement { match, builder ->
            builder.content(arguments.getValue(match.group(1)).replace("§", VISIBLE_SECTION_SIGN))
        }
    }
}

private const val VISIBLE_SECTION_SIGN = "\\u00A7"
private val serializer = LegacyComponentSerializer.legacySection()

@Suppress("DEPRECATION")
internal fun CommandSender.messageLocale(): Locale? {
    val player = this as? Player ?: return null
    // Paper's Locale can substitute US English for an invalid client tag.
    val clientTag: String? = player.getLocale()
    return clientTag?.let(::parseLocaleTag) ?: Locale.ROOT
}

/** Renders separately for each recipient and delivers on the server thread. */
internal fun broadcastMessage(
    message: Message,
    recipients: Iterable<CommandSender>,
    messages: MessageService,
    logger: Logger,
) {
    require(message.channel != MessageChannel.LOG) { "A log entry has no broadcast audience" }

    for (recipient in recipients) {
        val rendered = messages.resolve(message, recipient.messageLocale())
        deliverMessage(rendered, recipient, logger)
    }
}
