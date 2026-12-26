// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.delivery

import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageChannel
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.RenderedMessage
import ru.h1karo.sharecontrol.messages.parseLocaleTag
import java.util.Locale
import java.util.logging.Logger

/** Converts template formatting to native Adventure styles for Paper audiences. */
internal fun deliverMessage(
    message: RenderedMessage,
    recipient: Audience,
    logger: Logger,
) {
    when (message.channel) {
        MessageChannel.CHAT -> recipient.sendMessage(serializer.deserialize(message.text))
        MessageChannel.ACTION_BAR -> recipient.sendActionBar(serializer.deserialize(message.text))
        MessageChannel.LOG -> logger.info(message.text)
    }
}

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
        val rendered = messages.render(message, recipient.messageLocale())
        deliverMessage(rendered, recipient, logger)
    }
}
