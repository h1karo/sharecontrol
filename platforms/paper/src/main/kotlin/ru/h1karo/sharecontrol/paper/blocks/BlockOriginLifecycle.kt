// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.google.inject.Inject
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.blocks.BlockPermissions
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.runtime.LifecycleComponent

internal class BlockOriginLifecycle
    @Inject
    constructor(
        private val plugin: JavaPlugin,
        private val settings: PluginSettings,
        private val access: PaperAccess,
        private val marks: PaperBlockMarks,
        private val pending: PendingBlockChanges,
        private val messages: MessageService,
    ) : LifecycleComponent {
        private val listeners = mutableListOf<Listener>()
        private val registeredActions = mutableListOf<ActionPermission>()

        @Suppress("TooGenericExceptionCaught")
        override fun start() {
            try {
                for (action in listOf(BlockPermissions.PLACE, BlockPermissions.BYPASS_PROTECTION)) {
                    access.register(action)
                    registeredActions += action
                }

                val eventMessages = BlockEventMessages(plugin.logger, messages)
                val markCleanup = BlockMarkCleanup(plugin.logger, marks, pending)
                val restore = RestoreBlockStates(plugin.logger)
                val refunds = BedRefunds(plugin)
                val single = SingleBlockPlacement(plugin.logger, marks, pending, markCleanup)
                val multipart = MultipartBlockPlacement(marks, pending, restore, refunds, eventMessages)
                val cleanup = BedMarkCleanup(plugin, marks, pending)
                val mining = BedBlockMining(marks, pending, restore, cleanup)
                listeners += cleanup
                listeners += BlockOriginListener(settings, access, pending, single, multipart, eventMessages)
                listeners += refunds
                listeners += BlockMiningListener(settings, access, marks, pending, mining, eventMessages)
                listeners += BedUseGuard(mining)
                val journal = MovementJournal(plugin, marks)
                pending.movements = journal
                val movement = PistonMovement(marks, pending, journal, settings, plugin.logger)
                listeners += BlockMovementGuard(marks, pending, movement, mining)
                listeners += journal
                listeners += BlockTransformationGuard(marks, pending)
                val manager = plugin.server.pluginManager
                listeners.forEach { manager.registerEvents(it, plugin) }
            } catch (failure: Throwable) {
                runCatching { stop() }.exceptionOrNull()?.let { cleanupFailure ->
                    if (cleanupFailure !== failure) {
                        failure.addSuppressed(cleanupFailure)
                    }
                }
                throw failure
            }
        }

        override fun stop() {
            try {
                listeners.forEach(HandlerList::unregisterAll)
                pending.close()
            } finally {
                pending.movements = PendingBlockLookup { false }
                listeners.clear()
                registeredActions.asReversed().forEach(access::unregister)
                registeredActions.clear()
            }
        }
    }
