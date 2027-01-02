// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.updates

import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.delivery.deliverMessage
import ru.h1karo.sharecontrol.paper.delivery.messageLocale
import java.util.logging.Logger

internal class UpdateJoinListener(
    private val notice: (checkPermission: (String) -> Boolean) -> Message?,
    private val access: PaperAccess,
    private val messages: MessageService,
    private val logger: () -> Logger,
) : Listener {
    @EventHandler(priority = EventPriority.MONITOR)
    fun onJoin(event: PlayerJoinEvent) {
        val player = event.player
        val message = notice { node -> access.checkCommandAndReport(player, node) } ?: return
        deliverMessage(messages.resolve(message, player.messageLocale()), player, logger())
    }
}
