// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.updates

import com.google.inject.Inject
import org.bukkit.plugin.IllegalPluginAccessException
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.messages.Message
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.config.runtime.PaperConfiguration
import ru.h1karo.sharecontrol.paper.config.runtime.UpdateScheduleException
import ru.h1karo.sharecontrol.paper.lifecycle.ListenerGroup
import ru.h1karo.sharecontrol.updates.PreparedUpdateChange
import ru.h1karo.sharecontrol.updates.UpdatePlatform
import ru.h1karo.sharecontrol.updates.UpdateSettings

internal class PaperUpdatePlatform
    @Inject
    constructor(
        private val plugin: JavaPlugin,
        private val config: PaperConfiguration,
        private val access: PaperAccess,
        private val messages: MessageService,
    ) : UpdatePlatform {
        override fun enqueueDelivery(task: Runnable) {
            try {
                plugin.server.scheduler.runTask(plugin, task)
            } catch (_: IllegalPluginAccessException) {
                // Paper stopped accepting tasks during shutdown.
            }
        }

        override fun observeSettings(prepare: (UpdateSettings) -> PreparedUpdateChange) = config.onUpdates(prepare)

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
            val listener = UpdateJoinListener(notice, access, messages, plugin::getLogger)
            val group = ListenerGroup(plugin)
            group.attach { listOf(listener) }
            return group
        }

        private companion object {
            const val TICKS_PER_MINUTE = 1200L
        }
    }
