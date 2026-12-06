// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.google.inject.Inject
import org.bukkit.event.HandlerList
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.blocks.BlockMarks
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
        private val marks: BlockMarks,
        private val pending: PendingBlockChanges,
        private val messages: MessageService,
    ) : LifecycleComponent {
        private var origin: BlockOriginListener? = null
        private var mining: BlockMiningListener? = null
        private var movement: BlockMovementGuard? = null
        private var transformations: BlockTransformationGuard? = null
        private val registeredActions = mutableListOf<ActionPermission>()

        @Suppress("TooGenericExceptionCaught")
        override fun start() {
            try {
                for (action in listOf(BlockPermissions.PLACE, BlockPermissions.BYPASS_PROTECTION)) {
                    access.register(action)
                    registeredActions += action
                }

                val markCleanup = BlockMarkCleanup(plugin.logger, marks, pending)
                val eventMessages = BlockEventMessages(plugin.logger, messages)
                val originListener =
                    BlockOriginListener(settings, access, marks, pending, markCleanup, eventMessages)
                val miningListener =
                    BlockMiningListener(settings, access, marks, pending, markCleanup, eventMessages)
                val movementGuard = BlockMovementGuard(marks, pending)
                val transformationGuard = BlockTransformationGuard(marks, pending)
                origin = originListener
                mining = miningListener
                movement = movementGuard
                transformations = transformationGuard

                val manager = plugin.server.pluginManager
                manager.registerEvents(originListener, plugin)
                manager.registerEvents(miningListener, plugin)
                manager.registerEvents(movementGuard, plugin)
                manager.registerEvents(transformationGuard, plugin)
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
                origin?.let(HandlerList::unregisterAll)
                mining?.let(HandlerList::unregisterAll)
                movement?.let(HandlerList::unregisterAll)
                transformations?.let(HandlerList::unregisterAll)
                pending.close()
            } finally {
                origin = null
                mining = null
                movement = null
                transformations = null
                registeredActions.asReversed().forEach(access::unregister)
                registeredActions.clear()
            }
        }
    }
