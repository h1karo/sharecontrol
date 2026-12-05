// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.google.inject.Inject
import org.bukkit.event.HandlerList
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.access.ActionPermission
import ru.h1karo.sharecontrol.core.blocks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.BlockPermissions
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.worldpolicy.WorldPolicySettings
import ru.h1karo.sharecontrol.runtime.LifecycleComponent

internal class BlockOriginLifecycle
    @Inject
    constructor(
        private val plugin: JavaPlugin,
        private val settings: WorldPolicySettings,
        private val access: PaperAccess,
        private val marks: BlockMarks,
    ) : LifecycleComponent {
        private var changes: PendingBlockChanges? = null
        private var origin: BlockOriginListener? = null
        private var mining: BlockMiningListener? = null
        private var movement: BlockMovementGuard? = null
        private val registeredActions = mutableListOf<ActionPermission>()

        @Suppress("TooGenericExceptionCaught")
        override fun start() {
            try {
                for (action in listOf(BlockPermissions.PLACE, BlockPermissions.BYPASS_PROTECTION)) {
                    access.register(action)
                    registeredActions += action
                }

                val pending = PendingBlockChanges(plugin)
                val markCleanup = BlockMarkCleanup(plugin.logger, marks, pending)
                val originListener = BlockOriginListener(plugin.logger, settings, access, marks, pending, markCleanup)
                val miningListener = BlockMiningListener(settings, access, marks, pending, markCleanup)
                val movementGuard = BlockMovementGuard(marks, pending)
                changes = pending
                origin = originListener
                mining = miningListener
                movement = movementGuard

                val manager = plugin.server.pluginManager
                manager.registerEvents(originListener, plugin)
                manager.registerEvents(miningListener, plugin)
                manager.registerEvents(movementGuard, plugin)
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
                changes?.close()
            } finally {
                changes = null
                origin = null
                mining = null
                movement = null
                registeredActions.asReversed().forEach(access::unregister)
                registeredActions.clear()
            }
        }
    }
