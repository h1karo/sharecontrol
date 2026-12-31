// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks.changes.events

import org.bukkit.entity.Player
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.delivery.deliverMessage
import ru.h1karo.sharecontrol.paper.delivery.messageLocale
import java.util.logging.Logger

internal class BlockEventMessages(
    private val logger: Logger,
    private val messages: MessageService,
) {
    fun sendNotice(
        player: Player,
        message: Message,
    ) {
        val rendered = messages.resolve(message, player.messageLocale())
        deliverMessage(rendered, player, logger)
    }
}
