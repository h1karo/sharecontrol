// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.updates

import com.google.inject.Inject
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.plugin.IllegalPluginAccessException
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.access.ActionAccessResult
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.config.runtime.PaperConfiguration
import ru.h1karo.sharecontrol.paper.config.runtime.UpdateScheduleException
import ru.h1karo.sharecontrol.paper.delivery.deliverMessage
import ru.h1karo.sharecontrol.paper.delivery.messageLocale
import ru.h1karo.sharecontrol.paper.lifecycle.ListenerGroup
import ru.h1karo.sharecontrol.updates.UpdatePlatform
import ru.h1karo.sharecontrol.updates.UpdateSettings
import java.util.concurrent.Executor

internal class PaperUpdatePlatform
    @Inject
    constructor(
        private val plugin: JavaPlugin,
        private val config: PaperConfiguration,
        private val access: PaperAccess,
        private val messages: MessageService,
    ) : UpdatePlatform {
        override val delivery =
            Executor { task ->
                try {
                    plugin.server.scheduler.runTask(plugin, task)
                } catch (_: IllegalPluginAccessException) {
                    // Paper stopped accepting tasks during shutdown.
                }
            }

        override fun observeSettings(prepare: (UpdateSettings) -> Runnable): AutoCloseable = config.onUpdates(prepare)

        @Suppress("TooGenericExceptionCaught")
        override fun repeat(
            minutes: Int,
            refresh: () -> Unit,
        ): AutoCloseable {
            val ticks = minutes * TICKS_PER_MINUTE
            val task =
                try {
                    plugin.server.scheduler.runTaskTimer(plugin, Runnable(refresh), ticks, ticks)
                } catch (failure: RuntimeException) {
                    throw UpdateScheduleException(failure)
                }
            return AutoCloseable { task.cancel() }
        }

        override fun onJoin(notice: (checkPermission: (String) -> Boolean) -> Message?): AutoCloseable {
            val listener =
                object : Listener {
                    @EventHandler(priority = EventPriority.MONITOR)
                    fun onJoin(event: PlayerJoinEvent) {
                        val player = event.player
                        val message =
                            notice { node ->
                                val result = access.checkCommand(player, node)
                                access.reportFailure(node, result)
                                result == ActionAccessResult.Allowed
                            } ?: return
                        deliverMessage(messages.resolve(message, player.messageLocale()), player, plugin.logger)
                    }
                }
            val group = ListenerGroup(plugin)
            group.attach { listOf(listener) }
            return group
        }

        private companion object {
            const val TICKS_PER_MINUTE = 1200L
        }
    }
