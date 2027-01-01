// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.google.inject.Inject
import org.bukkit.event.Listener
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing.BedRefundQueue
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockChanges
import ru.h1karo.sharecontrol.paper.blocks.mining.BedMarkCleanup
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementJournal
import ru.h1karo.sharecontrol.paper.blocks.placement.items.PlacementItemChecks
import ru.h1karo.sharecontrol.paper.blocks.placement.items.PlacementItemUses
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses
import ru.h1karo.sharecontrol.paper.lifecycle.Cleanup
import ru.h1karo.sharecontrol.paper.lifecycle.ListenerGroup
import ru.h1karo.sharecontrol.paper.storage.saves.PlayerFiles
import ru.h1karo.sharecontrol.runtime.LifecycleComponent

internal class BlockOriginLifecycle
    @Inject
    @Suppress("LongParameterList")
    constructor(
        private val plugin: JavaPlugin,
        registration: ListenerGroup.Registration,
        private val batches: BlockMarkBatches,
        private val journal: MovementJournal,
        private val pending: PendingBlockChanges,
        private val actions: ProfileActionGuard,
        private val profiles: ProfileAccess,
        private val files: PlayerFiles,
        private val inventoryUses: ProfileInventoryUses,
        private val checks: PlacementItemChecks.Resolver,
        private val listeners: BlockListeners,
    ) : LifecycleComponent {
        private var refunds: BedRefundQueue? = null
        private var itemUses: PlacementItemUses? = null
        private val group =
            ListenerGroup(
                registration,
                beforeDetach = { refunds?.close() },
                afterDetach = ::finishPendingWork,
            )

        override fun start() = group.attach(::activate)

        private fun activate(): List<Listener> {
            val queue = BedRefundQueue.load(plugin, profiles, actions, files, plugin.server::getPlayer)
            refunds = queue
            val uses = PlacementItemUses(queue, actions, inventoryUses, checks.resolve())
            itemUses = uses

            val cleanup = BedMarkCleanup({ plugin }, batches, pending)
            val handlers = listeners.assemble(plugin.logger, queue, uses, cleanup)
            cleanup.trackLoaded()
            journal.start()
            return handlers
        }

        override fun stop() = group.close()

        private fun finishPendingWork() {
            val cleanup = Cleanup()
            cleanup.attempt { itemUses?.finishTick() }
            cleanup.attempt { pending.close() }
            refunds = null
            itemUses = null
            cleanup.attempt(journal::stop)
            cleanup.finish()
        }
    }
