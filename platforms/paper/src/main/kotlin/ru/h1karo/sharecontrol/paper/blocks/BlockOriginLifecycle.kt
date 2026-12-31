// SPDX-FileCopyrightText: 2026 ShareControl
// SPDX-License-Identifier: GPL-3.0-or-later

package ru.h1karo.sharecontrol.paper.blocks

import com.google.inject.Inject
import org.bukkit.event.Listener
import org.bukkit.plugin.java.JavaPlugin
import ru.h1karo.sharecontrol.core.blocks.marks.BlockMarks
import ru.h1karo.sharecontrol.core.blocks.marks.batch.BlockMarkBatches
import ru.h1karo.sharecontrol.core.profiles.ProfileAccess
import ru.h1karo.sharecontrol.messages.MessageService
import ru.h1karo.sharecontrol.paper.access.PaperAccess
import ru.h1karo.sharecontrol.paper.blocks.changes.PendingBlockChanges
import ru.h1karo.sharecontrol.paper.config.PluginSettings
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileActionGuard
import ru.h1karo.sharecontrol.paper.event.profiles.access.ProfileInventoryUses
import ru.h1karo.sharecontrol.paper.lifecycle.Cleanup
import ru.h1karo.sharecontrol.paper.lifecycle.ListenerGroup
import ru.h1karo.sharecontrol.runtime.LifecycleComponent

internal class BlockOriginLifecycle
    @Inject
    @Suppress("LongParameterList")
    constructor(
        private val plugin: JavaPlugin,
        private val settings: PluginSettings,
        private val access: PaperAccess,
        private val marks: BlockMarks,
        private val batches: BlockMarkBatches,
        private val journal: MovementJournal,
        private val pending: PendingBlockChanges,
        private val messages: MessageService,
        private val actions: ProfileActionGuard,
        private val profiles: ProfileAccess,
        private val inventoryUses: ProfileInventoryUses,
    ) : LifecycleComponent {
        private var refunds: BedRefunds? = null
        private var itemUses: PlacementItemUses? = null
        private val group =
            ListenerGroup(
                plugin,
                beforeDetach = { refunds?.close() },
                afterDetach = ::finishPendingWork,
            )

        override fun start() = group.attach(::createListeners)

        private fun createListeners(): List<Listener> {
            val eventMessages = BlockEventMessages(plugin.logger, messages)
            val markCleanup = BlockMarkCleanup(plugin.logger, marks, pending)
            val restore = RestoreBlockStates(plugin.logger)
            val refunds = BedRefunds.load(plugin, profiles, actions, plugin.server::getPlayer)
            this.refunds = refunds
            val itemUses = PlacementItemUses(refunds, actions, inventoryUses)
            this.itemUses = itemUses

            val single = SingleBlockPlacement(plugin.logger, marks, pending, markCleanup)
            val multipart = MultipartBlockPlacement(batches, pending, restore, itemUses, eventMessages)
            val cleanup = BedMarkCleanup({ plugin }, batches, pending).also(BedMarkCleanup::trackLoaded)
            val mining = BedBlockMining(batches, pending, restore, cleanup)
            val placement = BlockOriginListener(settings, access, pending, single, multipart, eventMessages, actions)
            val breaks = miningListener(mining, eventMessages)
            val bedUse = BedUseGuard(mining)

            journal.start()
            val movement = PistonMovement(batches, pending, journal, settings, plugin.logger)
            return listOf(
                cleanup,
                placement,
                refunds,
                breaks,
                bedUse,
                BlockMovementGuard(marks, pending, movement, mining),
                journal,
                BlockTransformationGuard(marks, pending),
            )
        }

        private fun miningListener(
            mining: BedBlockMining,
            eventMessages: BlockEventMessages,
        ): BlockMiningListener =
            BlockMiningListener(
                settings,
                access,
                marks,
                pending,
                mining,
                eventMessages,
                actions,
                inventoryUses,
            )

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
