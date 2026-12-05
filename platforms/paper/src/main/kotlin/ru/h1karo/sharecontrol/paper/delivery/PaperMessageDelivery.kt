// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.delivery

import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageChannel
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.messages.RenderedMessage
import java.util.logging.Logger

/** Delivers formatted text without interpreting it as Adventure markup. */
internal fun deliverMessage(
    message: RenderedMessage,
    recipient: Audience,
    logger: Logger,
) {
    when (message.channel) {
        MessageChannel.CHAT -> recipient.sendMessage(Component.text(message.text))
        MessageChannel.ACTION_BAR -> recipient.sendActionBar(Component.text(message.text))
        MessageChannel.LOG -> logger.info(message.text)
    }
}

/** Renders separately for each player and delivers on the server thread. */
internal fun broadcastMessage(
    message: Message,
    recipients: Iterable<Player>,
    messages: MessageService,
    logger: Logger,
) {
    require(message.channel != MessageChannel.LOG) { "A log entry has no broadcast audience" }

    for (recipient in recipients) {
        val rendered = messages.render(message, recipient.locale())
        deliverMessage(rendered, recipient, logger)
    }
}
