// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.google.inject.Inject
import org.bukkit.event.Listener
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.blocks.marks.edit.InspectBlockMark
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.blocks.beds.BedOriginReader
import ru.h1karo.sharecontrol.paper.blocks.beds.BedUseGuard
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing.BedRefundListener
import ru.h1karo.sharecontrol.paper.blocks.beds.refunds.processing.BedRefundQueue
import ru.h1karo.sharecontrol.paper.blocks.changes.events.BlockEventMessages
import ru.h1karo.sharecontrol.paper.blocks.changes.recovery.BlockMarkCleanup
import ru.h1karo.sharecontrol.paper.blocks.changes.recovery.RestoreBlockStates
import ru.h1karo.sharecontrol.paper.blocks.changes.reservations.PendingBlockChanges
import ru.h1karo.sharecontrol.paper.blocks.effects.BlockEffectOriginReader
import ru.h1karo.sharecontrol.paper.blocks.effects.BlockTransformationGuard
import ru.h1karo.sharecontrol.paper.blocks.effects.ExplosionListener
import ru.h1karo.sharecontrol.paper.blocks.mining.BedBlockMining
import ru.h1karo.sharecontrol.paper.blocks.mining.BedMarkCleanup
import ru.h1karo.sharecontrol.paper.blocks.mining.BlockMiningListener
import ru.h1karo.sharecontrol.paper.blocks.movement.PistonListener
import ru.h1karo.sharecontrol.paper.blocks.movement.PistonMovement
import ru.h1karo.sharecontrol.paper.blocks.movement.journal.MovementJournal
import ru.h1karo.sharecontrol.paper.blocks.placement.BlockPlacementListener
import ru.h1karo.sharecontrol.paper.blocks.placement.MultipartBlockPlacement
import ru.h1karo.sharecontrol.paper.blocks.placement.SingleBlockPlacement
import ru.h1karo.sharecontrol.paper.blocks.placement.items.PaperPlacementItemChecks
import ru.h1karo.sharecontrol.paper.blocks.placement.items.PlacementItemUses
import ru.h1karo.sharecontrol.paper.config.PluginSettings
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
        private val settings: PluginSettings,
        private val access: PaperAccess,
        private val marks: BlockMarks,
        private val inspect: InspectBlockMark,
        private val batches: BlockMarkBatches,
        private val journal: MovementJournal,
        private val pending: PendingBlockChanges,
        private val messages: MessageService,
        private val actions: ProfileActionGuard,
        private val profiles: ProfileAccess,
        private val files: PlayerFiles,
        private val inventoryUses: ProfileInventoryUses,
    ) : LifecycleComponent {
        private var refunds: BedRefundQueue? = null
        private var itemUses: PlacementItemUses? = null
        private val group =
            ListenerGroup(
                registration,
                beforeDetach = { refunds?.close() },
                afterDetach = ::finishPendingWork,
            )

        override fun start() = group.attach(::createListeners)

        private fun createListeners(): List<Listener> {
            val logger = plugin.logger
            val eventMessages = BlockEventMessages(logger, messages)
            val markCleanup = BlockMarkCleanup(plugin.logger, marks, pending)
            val restore = RestoreBlockStates(plugin.logger)
            val refunds = BedRefundQueue.load(plugin, profiles, actions, files, plugin.server::getPlayer)
            this.refunds = refunds
            val checks = PaperPlacementItemChecks.resolve()
            val itemUses = PlacementItemUses(refunds, actions, inventoryUses, checks)
            this.itemUses = itemUses

            val single = SingleBlockPlacement(plugin.logger, marks, inspect, pending, markCleanup)
            val multipart = MultipartBlockPlacement(batches, pending, restore, itemUses, eventMessages, logger)

            val cleanup = BedMarkCleanup({ plugin }, batches, pending)
            cleanup.trackLoaded()
            val beds = BedOriginReader(batches, pending)
            val mining = BedBlockMining(pending, restore, cleanup)
            val placement =
                BlockPlacementListener(
                    settings,
                    access,
                    pending,
                    single,
                    multipart,
                    eventMessages,
                    actions,
                    itemUses,
                    logger,
                )
            val breaks =
                BlockMiningListener(
                    settings,
                    access,
                    inspect,
                    pending,
                    beds,
                    mining,
                    markCleanup,
                    eventMessages,
                    actions,
                    inventoryUses,
                )
            val bedUse = BedUseGuard(beds)

            journal.start()
            val movement = PistonMovement(batches, pending, journal, settings, plugin.logger)
            val origins = BlockEffectOriginReader(inspect, pending, beds)
            return listOf(
                cleanup,
                placement,
                BedRefundListener(refunds),
                breaks,
                bedUse,
                PistonListener(pending, movement, origins),
                ExplosionListener(origins),
                journal,
                BlockTransformationGuard(inspect, pending),
            )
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
